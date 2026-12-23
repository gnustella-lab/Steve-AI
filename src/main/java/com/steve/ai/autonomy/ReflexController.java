package com.steve.ai.autonomy;

import com.steve.ai.action.Task;
import com.steve.ai.action.actions.BaseAction;
import com.steve.ai.action.actions.CombatAction;
import com.steve.ai.action.actions.ConsumeItemAction;
import com.steve.ai.autonomy.needs.NeedSensor;
import com.steve.ai.autonomy.needs.ReflexPolicy;
import com.steve.ai.autonomy.needs.ReflexPolicy.Reflex;
import com.steve.ai.autonomy.needs.ReflexPolicy.Situation;
import com.steve.ai.autonomy.needs.Shelter;
import com.steve.ai.config.SteveConfig;
import com.steve.ai.entity.SteveEntity;
import com.steve.ai.execution.AgentState;
import com.steve.ai.security.PermissionManager;
import com.steve.ai.security.WildResources;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.Map;

/**
 * Reacts to danger before the executive gets its turn. While a reaction is running, plans wait; once
 * it is over, the interrupted goal is observed and planned again.
 */
public final class ReflexController {
    private static final double AWARENESS = 16;
    private static final int MEAL_TICKS = 40;
    private static final int FREE_HEAD_TICKS = 5;
    private static final double FLEE_SPEED = 1.5;
    private static final int FLEE_OPTIONS = 8;
    private static final double CAUGHT_RANGE = 3;
    private static final double SHAKEN_OFF_RANGE = 5;

    private final SteveEntity steve;
    private Reflex current = Reflex.NONE;
    private LivingEntity threat;
    private BaseAction fight;
    private int mealCooldown;
    /** The threat was within reach although Steve ran; true until he gains some distance. */
    private boolean cornered;
    private int ticks;

    public ReflexController(SteveEntity steve) {
        this.steve = steve;
    }

    /** @return true while a reaction needs the body, so that nothing else may move it */
    public boolean tick() {
        if (mealCooldown > 0) mealCooldown--;
        if (!isEnabled()) {
            finish();
            return false;
        }
        if (ticks % FREE_HEAD_TICKS == 0) freeHead();
        if ((++ticks + steve.getId()) % SteveConfig.REFLEX_INTERVAL_TICKS.get() == 0) decide();
        if (fight != null) {
            fight.tick();
            if (fight.isComplete()) finish();
        }
        return current != Reflex.NONE;
    }

    /** Sand and gravel fall into fresh tunnels. Whatever is in his head's place, or in its side, has to go at once. */
    private void freeHead() {
        if (!steve.isInWall() || !(steve.level() instanceof ServerLevel level)) return;
        AABB head = AABB.ofSize(steve.getEyePosition(), steve.getBbWidth(), 1.0E-6, steve.getBbWidth());
        for (BlockPos position : BlockPos.betweenClosed(head)) {
            if (level.getBlockState(position).isSuffocating(level, position) && mayFree(level, position)) {
                steve.breakBlockIntoInventory(position.immutable());
            }
        }
    }

    private boolean mayFree(ServerLevel level, BlockPos position) {
        return !PermissionManager.getInstance().isProtected(level, position)
            && (WildResources.isNaturalGround(level.getBlockState(position)) || isOwnWall(position)
                || WildResources.isNaturalObstacle(level, position, steve.getMemory().getNeeds().getPlacedChests()));
    }

    private boolean isOwnWall(BlockPos position) {
        return steve.getMemory().getNeeds().getShelter().contains(position);
    }

    public Reflex current() {
        return current;
    }

    private boolean isEnabled() {
        AutonomyController controller = steve.getAutonomyController();
        return SteveConfig.REFLEXES.get() && steve.isAlive()
            && controller.getMode() != AutonomyMode.OFF
            && !controller.isStopped() && controller.getState() != AgentState.PAUSED;
    }

    private void decide() {
        threat = nearestThreat();
        double distance = threat == null ? Double.POSITIVE_INFINITY : steve.distanceTo(threat);
        if (distance > SHAKEN_OFF_RANGE) {
            cornered = false;
        } else if (current == Reflex.FLEE && distance <= CAUGHT_RANGE) {
            cornered = true;
        }
        Item meal = NeedSensor.bestMeal(steve);
        boolean onOrders = steve.getActionExecutor().isRunning("attack")
            && !steve.getAutonomyController().isSelfDirected();
        Reflex next = new ReflexPolicy(SteveConfig.REFLEX_FLEE_HEALTH.get(), SteveConfig.REFLEX_EAT_HEALTH.get())
            .decide(new Situation(steve.getHealth(), meal != null && mealCooldown == 0, distance,
                threat != null && mustNotBeFought(threat), Shelter.isInside(steve), onOrders,
                cornered));

        // Keep running until the threat has lost track, not just until it is one block out of range.
        if (current == Reflex.FLEE && threat != null && next != Reflex.FIGHT) next = Reflex.FLEE;
        switch (next) {
            case NONE -> finish();
            case EAT -> {
                finish();
                eat(meal);
            }
            case FIGHT -> fight();
            case FLEE -> flee();
        }
    }

    /** Eating takes no movement, so the running action goes on. */
    private void eat(Item meal) {
        if (!mayUse("consume_item")) return;
        BaseAction eat = new ConsumeItemAction(steve, new Task("consume_item",
            Map.of("item", BuiltInRegistries.ITEM.getKey(meal).toString())));
        eat.start();
        eat.tick();
        mealCooldown = MEAL_TICKS;
    }

    private void fight() {
        if (current == Reflex.FIGHT || !mayUse("attack")) return;
        takeOver(Reflex.FIGHT);
        fight = CombatAction.against(steve, threat);
        fight.start();
    }

    private void flee() {
        if (current != Reflex.FLEE) {
            if (!mayUse("pathfind")) return;
            takeOver(Reflex.FLEE);
        }
        if (!steve.getNavigation().isDone()) return;
        Vec3 refuge = null;
        for (int option = 0; option < FLEE_OPTIONS; option++) {
            Vec3 candidate = DefaultRandomPos.getPosAway(steve, 16, 7, threat.position());
            if (candidate != null && (refuge == null
                    || threat.distanceToSqr(candidate) > threat.distanceToSqr(refuge))) refuge = candidate;
        }
        if (refuge != null) steve.getNavigation().moveTo(refuge.x, refuge.y, refuge.z, FLEE_SPEED);
    }

    private void takeOver(Reflex reflex) {
        finish();
        steve.getAutonomyController().interruptForReflex();
        steve.getNavigation().stop();
        current = reflex;
    }

    private void finish() {
        if (fight != null && !fight.isComplete()) fight.cancel();
        fight = null;
        if (current == Reflex.FLEE) steve.getNavigation().stop();
        current = Reflex.NONE;
    }

    /**
     * Only mobs that are after Steve count; most hostile mobs ignore him until he hits them. A mob
     * frozen in a chunk that does not tick can neither hurt him nor be defeated.
     */
    private LivingEntity nearestThreat() {
        ServerLevel level = (ServerLevel) steve.level();
        return level.getEntitiesOfClass(Mob.class, steve.getBoundingBox().inflate(AWARENESS),
                mob -> mob.isAlive() && level.isPositionEntityTicking(mob.blockPosition())
                    && !(mob instanceof SteveEntity) && isAfterSteve(mob)).stream()
            .min(Comparator.comparingDouble(steve::distanceToSqr)).orElse(null);
    }

    private boolean isAfterSteve(Mob mob) {
        // The game itself forgets the last attacker after a few seconds.
        return mob.getTarget() == steve || steve.getLastHurtByMob() == mob;
    }

    /** Creepers explode in melee, and a tame animal belongs to a player. */
    private static boolean mustNotBeFought(LivingEntity threat) {
        return threat instanceof Creeper || threat instanceof TamableAnimal pet && pet.isTame();
    }

    private boolean mayUse(String action) {
        return PermissionManager.getInstance().canExecute(steve.getUUID(), steve.getSteveName(), action);
    }
}
