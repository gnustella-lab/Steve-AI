package com.steve.ai.autonomy;

import com.steve.ai.SteveMod;
import com.steve.ai.action.ActionResult;
import com.steve.ai.action.Task;
import com.steve.ai.autonomy.ladder.AdvancementLadder;
import com.steve.ai.autonomy.ladder.ItemPlanner;
import com.steve.ai.autonomy.ladder.Ladder;
import com.steve.ai.autonomy.ladder.Rung;
import com.steve.ai.autonomy.life.Backoff;
import com.steve.ai.autonomy.life.LifeRecord;
import com.steve.ai.autonomy.life.RetryPolicy;
import com.steve.ai.autonomy.needs.Need;
import com.steve.ai.autonomy.needs.NeedGoal;
import com.steve.ai.autonomy.needs.NeedPlanner;
import com.steve.ai.autonomy.needs.NeedScores;
import com.steve.ai.autonomy.needs.NeedSensor;
import com.steve.ai.autonomy.needs.NeedWorld;
import com.steve.ai.autonomy.needs.NeedsMemory;
import com.steve.ai.autonomy.needs.WorkSteps;
import com.steve.ai.config.SteveConfig;
import com.steve.ai.entity.SteveEntity;
import com.steve.ai.util.ModApi;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Decides what a PROACTIVE Steve does when nobody asked for anything, and plans it step by step.
 *
 * <p>In this order: fetch what he lost by dying, look after his needs, try blocked orders again, be
 * home before dark, and climb the advancement ladder. None of it calls the LLM.</p>
 */
final class SelfDirection {
    private enum Aim { RECOVER, HOME, LADDER }

    /** What to do now: tasks to run, or a verdict when there are none. */
    record Step(Verdict verdict, List<Task> tasks, String reason) {
        enum Verdict { ACT, DONE, STUCK, DROP }

        static Step act(List<Task> tasks) { return new Step(Verdict.ACT, tasks, ""); }
        static Step done(String reason) { return new Step(Verdict.DONE, List.of(), reason); }
        static Step stuck(String reason) { return new Step(Verdict.STUCK, List.of(), reason); }
        static Step drop() { return new Step(Verdict.DROP, List.of(), ""); }
    }

    private static final String AIM = "aim";
    private static final String RUNG = "rung";
    private static final String HORIZONS = "horizons";
    private static final String EXPLORED = "explored";
    private static final String BLOCKED_ROUTES = "blockedRoutes";
    private static final String NO_DIGGING_UNTIL = "noDiggingUntil";

    /** Bounds for one self-created goal; when they run out, it waits for its retry. */
    private static final int MAX_NEED_HORIZONS = 48;
    private static final int MAX_LADDER_HORIZONS = 200;
    private static final int MAX_TRAVEL_HORIZONS = 32;
    private static final int MAX_EXPLORATIONS = 8;
    private static final int MAX_BLOCKED_ROUTES = 5;

    private static final int DAY = 24_000;
    private static final int GO_HOME_TIME = 11_500;
    private static final int LOST_ITEMS_PATIENCE = 6_000;
    private static final int AT_HOME = 10;
    private static final int AT_SPOT = 4;

    private final SteveEntity steve;
    private final NeedPlanner needPlanner = new NeedPlanner();
    private final ItemPlanner itemPlanner = new ItemPlanner();
    /** Needs, aims and rungs that had to be given up and wait for their next try. */
    private final Backoff failures = new Backoff(DAY);
    private long now;
    /** The last thing he did was to walk, so he is not in a mine of his own. */
    private boolean walkedHere;

    SelfDirection(SteveEntity steve) {
        this.steve = steve;
    }

    /** True for goals that this class created and has to plan. */
    static boolean owns(AgentGoal goal) {
        return NeedGoal.needOf(goal) != null || aimOf(goal) != null;
    }

    private static Aim aimOf(AgentGoal goal) {
        if (goal == null || goal.getOrigin() != GoalOrigin.AUTONOMOUS) return null;
        String name = String.valueOf(goal.getMetadata().get(AIM));
        for (Aim aim : Aim.values()) if (aim.name().equals(name)) return aim;
        return null;
    }

    void forgetFailures() {
        failures.clear();
    }

    // ── What next? ──────────────────────────────────────────────────

    /** The next goal, or null when there is nothing to do right now. */
    AgentGoal propose(long now, GoalBudget budget) {
        this.now = now;
        noteAchievements();
        if (hasLostItems() && !failures.isWaiting(Aim.RECOVER.name(), now) && !NeedSensor.isNight(steve)) {
            return aim(Aim.RECOVER, "Fetch what I lost", now, budget);
        }
        Optional<Need> need = urgentNeed();
        if (need.isPresent()) return NeedGoal.create(need.get(), SteveConfig.NEED_HIGH.get(), now, budget);
        AgentGoal order = blockedOrder(now);
        if (order != null) return order;
        if (isEvening()) {
            return isFarFromHome() && !failures.isWaiting(Aim.HOME.name(), now)
                ? aim(Aim.HOME, "Return home before dark", now, budget) : null;
        }
        if (!SteveConfig.LADDER.get()) return null;
        return Ladder.next(rungs(), life().getAdvancements(), failures.waiting(now)).map(rung -> {
            AgentGoal goal = aim(Aim.LADDER, "Advancement " + rung.id(), now, budget);
            goal.putMetadata(RUNG, rung.id());
            return goal;
        }).orElse(null);
    }

    private static AgentGoal aim(Aim aim, String description, long now, GoalBudget budget) {
        AgentGoal goal = AgentGoal.create(description, GoalOrigin.AUTONOMOUS, GoalPriority.AUTONOMOUS,
            null, now, budget);
        goal.putMetadata(AIM, aim.name());
        return goal;
    }

    private Optional<Need> urgentNeed() {
        return NeedScores.of(NeedSensor.read(steve)).mostUrgent(SteveConfig.NEED_LOW.get(), needsOnCooldown());
    }

    private Set<Need> needsOnCooldown() {
        return failures.waiting(now).stream().map(Need::tryParse).filter(java.util.Objects::nonNull)
            .collect(Collectors.toCollection(() -> EnumSet.noneOf(Need.class)));
    }

    /** An order that could not be carried out and is worth another try, or null. */
    private AgentGoal blockedOrder(long now) {
        for (AgentGoal goal : steve.getMemory().getPersistedGoals()) {
            if (!isWorthRetrying(goal)) continue;
            // Its blocked prerequisites belong to the old attempt.
            for (AgentGoal other : steve.getMemory().getPersistedGoals()) {
                if (goal.getId().equals(other.getParentGoalId())) steve.getMemory().removeGoal(other.getId());
            }
            steve.getMemory().removeGoal(goal.getId());
            return RetryPolicy.renew(goal, now);
        }
        return null;
    }

    private boolean isWorthRetrying(AgentGoal goal) {
        int retries = SteveConfig.MAX_BLOCKED_RETRIES.get();
        return RetryPolicy.isDue(goal, steve.level().getGameTime(), SteveConfig.BLOCKED_RETRY_TICKS.get(), retries)
            || RetryPolicy.isRetryable(goal, retries)
                && isCarried(String.valueOf(goal.getMetadata().get(RetryPolicy.MISSING_ITEM)));
    }

    // ── How? ────────────────────────────────────────────────────────

    /** Looks at the world again and plans the next short horizon of one of its own goals. */
    Step next(AgentGoal goal, long now) {
        this.now = now;
        Need need = NeedGoal.needOf(goal);
        if (need != null) return nextForNeed(goal, need);
        return switch (aimOf(goal)) {
            case RECOVER -> recover(goal);
            case HOME -> goHome(goal);
            case LADDER -> climb(goal);
        };
    }

    private Step nextForNeed(AgentGoal goal, Need need) {
        NeedScores scores = NeedScores.of(NeedSensor.read(steve));
        boolean waitingForMorning = need == Need.SHELTER && needs().hasShelter() && NeedSensor.isNight(steve);
        if (scores.get(need) >= NeedGoal.targetOf(goal) && !waitingForMorning) {
            return Step.done("The need was already satisfied");
        }
        if (scores.preempting(need, SteveConfig.NEED_LOW.get(), needsOnCooldown()).isPresent()) return Step.drop();
        if (NeedGoal.increment(goal, HORIZONS) > MAX_NEED_HORIZONS) return noProgress(goal);
        boolean mayTravel = NeedGoal.counter(goal, BLOCKED_ROUTES, 0) < MAX_BLOCKED_ROUTES;
        return act(goal, needPlanner.next(need, NeedSensor.look(steve, need, heading(goal), mayTravel)));
    }

    private Step recover(AgentGoal goal) {
        if (!hasLostItems()) return Step.done("Nothing is left to fetch");
        BlockPos spot = life().getDeathSpot();
        if (NeedGoal.increment(goal, HORIZONS) > MAX_TRAVEL_HORIZONS) return noProgress(goal);
        List<Task> pickup = NeedSensor.lostItemNear(steve, spot);
        if (!pickup.isEmpty()) return act(goal, pickup);
        if (steve.blockPosition().closerThan(spot, AT_SPOT)) {
            life().forgetLostItems();
            return Step.done("Everything that was left has been picked up");
        }
        return act(goal, travel(goal, spot));
    }

    private Step goHome(AgentGoal goal) {
        if (!isFarFromHome()) return Step.done("Back home");
        if (NeedGoal.increment(goal, HORIZONS) > MAX_TRAVEL_HORIZONS) return noProgress(goal);
        return act(goal, travel(goal, needs().getHome()));
    }

    private Step climb(AgentGoal goal) {
        Rung rung = rungs().stream().filter(candidate -> candidate.id().equals(goal.getMetadata().get(RUNG)))
            .findFirst().orElse(null);
        String item = rung == null ? null : rung.cheapestItem(this::isOwned);
        if (rung != null && isReached(rung)) {
            noteAchievements();
            return Step.done("The item is there");
        }
        if (item == null) return Step.stuck("I know no way to " + goal.getDescription());
        // Orders come first, also because the ladder would use up the item they were waiting for.
        if (urgentNeed().isPresent() || isEvening()
                || steve.getMemory().getPersistedGoals().stream().anyMatch(this::isWorthRetrying)) return Step.drop();
        int horizon = NeedGoal.increment(goal, HORIZONS);
        if (horizon > MAX_LADDER_HORIZONS) return noProgress(goal);
        NeedWorld world = NeedSensor.lookForMining(steve, heading(goal),
            horizon >= NeedGoal.counter(goal, NO_DIGGING_UNTIL, 0));
        return act(goal, itemPlanner.next(item, world));
    }

    private List<Task> travel(AgentGoal goal, BlockPos destination) {
        int blocked = NeedGoal.counter(goal, BLOCKED_ROUTES, 0);
        if (blocked >= MAX_BLOCKED_ROUTES) return List.of();
        if (NeedSensor.isUnderground(steve)) return List.of(new Task("surface", Map.of()));
        BlockPos hop = NeedSensor.hopTowards(steve, destination, blocked);
        return hop == null ? List.of() : List.of(WorkSteps.walkTo(hop));
    }

    private Step act(AgentGoal goal, List<Task> tasks) {
        if (tasks.isEmpty() && NeedSensor.isCutOff(steve)) {
            needs().getStuckSense().noWayOut(steve.feetPosition());
            // What he could not reach from in here may be easy to reach from outside.
            needs().forgetUnreachable();
            tasks = List.of(new Task("surface", Map.of()));
        }
        if (tasks.isEmpty()) return Step.stuck("I see no safe way to: " + goal.getDescription());
        String first = tasks.get(0).getAction();
        if ("pathfind".equals(first)) NeedGoal.increment(goal, EXPLORED);
        // Digging himself out only to walk back here would never end.
        if ("surface".equals(first) && walkedHere) needs().addDeadEnd(steve.feetPosition());
        return Step.act(tasks);
    }

    private static Step noProgress(AgentGoal goal) {
        return Step.stuck("No lasting progress on: " + goal.getDescription());
    }

    /** Direction for exploring, or a negative number when Steve has looked around enough. */
    private static int heading(AgentGoal goal) {
        return NeedGoal.counter(goal, EXPLORED, 0) >= MAX_EXPLORATIONS ? -1
            : Math.floorMod(goal.getId().hashCode(), 8) + NeedGoal.counter(goal, BLOCKED_ROUTES, 0) * 3;
    }

    // ── Learning from results ───────────────────────────────────────

    void onTaskDone(AgentGoal goal, Task task) {
        if (NeedGoal.needOf(goal) == Need.SPACE && "place".equals(task.getAction())) {
            needs().setChest(new BlockPos(task.getIntParameter("x", 0),
                task.getIntParameter("y", 0), task.getIntParameter("z", 0)));
        }
        walkedHere = "pathfind".equals(task.getAction());
        if ("craft".equals(task.getAction())) {
            steve.syncEquipmentToInventory();
            steve.getSteveInventory().equipBestArmor();
            steve.syncEquipmentFromInventory();
        }
        // Finding new ground is progress; only looking around in vain should add up.
        if ("gather".equals(task.getAction())) goal.putMetadata(EXPLORED, 0);
    }

    void onTaskFailed(AgentGoal goal, Task task, ActionResult result) {
        walkedHere = "pathfind".equals(task.getAction());
        if (isFailedWalk(task, result)) needs().getStuckSense().walkFailed(steve.feetPosition());
        switch (task.getAction()) {
            case "pathfind" -> NeedGoal.increment(goal, BLOCKED_ROUTES);
            // Walk on before trying the ground again.
            case "prospect" -> goal.putMetadata(NO_DIGGING_UNTIL, NeedGoal.counter(goal, HORIZONS, 0) + 3);
            default -> { }
        }
    }

    private boolean isFailedWalk(Task task, ActionResult result) {
        return switch (task.getAction()) {
            // Not even trying to walk into land that is not loaded says nothing about this place.
            case "pathfind" -> steve.level().isLoaded(new BlockPos(task.getIntParameter("x", 0),
                task.getIntParameter("y", 0), task.getIntParameter("z", 0)));
            case "search_resource" -> ActionResult.ERROR_PATHING.equals(result.getErrorCode());
            default -> false;
        };
    }

    /** The goal comes back by itself after a while. */
    void onBlocked(AgentGoal goal, long now) {
        if (aimOf(goal) == Aim.RECOVER) life().forgetLostItems();
        failures.failed(nameOf(goal), now, SteveConfig.NEED_RETRY_TICKS.get());
    }

    void onCompleted(AgentGoal goal) {
        failures.succeeded(nameOf(goal));
    }

    private static String nameOf(AgentGoal goal) {
        Need need = NeedGoal.needOf(goal);
        Aim aim = aimOf(goal);
        return need != null ? need.name()
            : aim == Aim.LADDER ? String.valueOf(goal.getMetadata().get(RUNG)) : aim.name();
    }

    // ── Facts ───────────────────────────────────────────────────────

    private void noteAchievements() {
        Set<String> done = life().getAdvancements();
        for (Rung rung : rungs()) {
            if (rung.isSupported() && !done.contains(rung.id()) && isReached(rung)) {
                life().finishAdvancement(rung.id());
                SteveMod.LOGGER.info("Steve '{}' reached {}", steve.getSteveName(), rung.id());
            }
        }
    }

    private boolean isReached(Rung rung) {
        return rung.clauses().stream().allMatch(clause -> clause.stream().anyMatch(this::isOwned));
    }

    private List<Rung> rungs() {
        return steve.level() instanceof ServerLevel level ? AdvancementLadder.read(level.getServer()) : List.of();
    }

    private boolean isOwned(String item) {
        return NeedSensor.owned(steve).containsKey(item);
    }

    private boolean isCarried(String item) {
        Identifier id = Identifier.tryParse(item.contains(":") ? item : "minecraft:" + item);
        return id != null && steve.getSteveInventory().count(ModApi.item(id)) > 0;
    }

    private boolean hasLostItems() {
        return life().hasLostItems(steve.level().getGameTime(), LOST_ITEMS_PATIENCE)
            && life().getDeathDimension().equals(dimension());
    }

    /** From late afternoon until dark. Underground the time of day does not matter. */
    private boolean isEvening() {
        long time = steve.level().getOverworldClockTime() % DAY;
        return time >= GO_HOME_TIME && time < GO_HOME_TIME + DAY / 8 && !NeedSensor.isNight(steve)
            && !NeedSensor.isUnderground(steve);
    }

    private boolean isFarFromHome() {
        return needs().hasHomeIn(dimension()) && !needs().isNearHome(steve.blockPosition(), dimension(), AT_HOME);
    }

    private NeedsMemory needs() {
        return steve.getMemory().getNeeds();
    }

    private LifeRecord life() {
        return steve.getMemory().getLife();
    }

    private String dimension() {
        return steve.level() instanceof ServerLevel level ? level.dimension().identifier().toString() : "";
    }
}
