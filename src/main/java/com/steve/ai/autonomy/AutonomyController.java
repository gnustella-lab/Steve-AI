package com.steve.ai.autonomy;

import com.steve.ai.SteveMod;
import com.steve.ai.action.ActionExecutor;
import com.steve.ai.action.ActionResult;
import com.steve.ai.action.Task;
import com.steve.ai.action.actions.Approach;
import com.steve.ai.autonomy.life.RetryPolicy;
import com.steve.ai.autonomy.needs.AutonomousActions;
import com.steve.ai.autonomy.needs.Need;
import com.steve.ai.autonomy.needs.NeedGoal;
import com.steve.ai.autonomy.needs.NeedScores;
import com.steve.ai.autonomy.needs.NeedSensor;
import com.steve.ai.autonomy.needs.NeedsMemory;
import com.steve.ai.autonomy.needs.Shelter;
import com.steve.ai.config.SteveConfig;
import com.steve.ai.entity.SteveEntity;
import com.steve.ai.execution.AgentState;
import com.steve.ai.execution.AgentStateMachine;
import com.steve.ai.llm.AutonomyPlanner;
import com.steve.ai.llm.PlanningContext;
import com.steve.ai.llm.ResponseParser;
import com.steve.ai.llm.TaskPlanner;
import com.steve.ai.memory.EpisodicMemoryEntry;
import com.steve.ai.memory.SteveMemory;
import com.steve.ai.memory.WorldFact;
import com.steve.ai.perception.ObservationService;
import com.steve.ai.perception.ObservationSnapshot;
import com.steve.ai.planning.Plan;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Server-thread executive for persistent goals. It schedules observation and async planning,
 * while ActionExecutor remains responsible only for tick-based action runtime.
 */
public final class AutonomyController {
    private final SteveEntity steve;
    private final ActionExecutor executor;
    private final AgentStateMachine stateMachine;
    private final GoalQueue goalQueue = new GoalQueue();
    private final GoalEvaluator goalEvaluator = new GoalEvaluator();
    private final LocalGoalPlanner localGoalPlanner = new LocalGoalPlanner();
    private List<LocalGoalPlanner.Request> localSequence;
    private final RecoveryEngine recoveryEngine = new RecoveryEngine();
    private final SelfDirection selfDirection;
    private final SkillUse skillUse;
    private final FailureTracker failureTracker;
    private final ObservationService observationService;
    private final AutonomyPlanner injectedPlanner;

    private AutonomyPlanner planner;
    private AgentGoal activeGoal;
    private ObservationSnapshot lastObservation;
    private ActionResult lastActionResult;
    private RecoveryDecision pendingRecovery;
    private CompletableFuture<ResponseParser.ParsedResponse> planningFuture;
    private long planningGeneration;
    private long planningRequestGeneration;
    private UUID planningGoalId;
    private long localTick;
    private long nextThinkTick;
    private int invalidResponseAttempts;
    private String lastFailure = "";
    private String lastSummary = "";
    private String lastFeedback = "";
    private long lastFeedbackTick = Long.MIN_VALUE;
    private boolean restored;
    private boolean stoppedLatch;
    private boolean shutdown;

    public AutonomyController(SteveEntity steve, ActionExecutor executor) {
        this(steve, executor, null);
    }

    /** Injection constructor used by deterministic tests and offline simulations. */
    public AutonomyController(SteveEntity steve, ActionExecutor executor, AutonomyPlanner planner) {
        this.steve = steve;
        this.executor = executor;
        this.stateMachine = executor.getStateMachine();
        this.injectedPlanner = planner;
        this.selfDirection = new SelfDirection(steve);
        this.skillUse = new SkillUse(steve);
        this.failureTracker = new FailureTracker(SteveConfig.AUTONOMY_MAX_REPEATED_FAILURE_FINGERPRINT.get());
        this.observationService = new ObservationService(SteveConfig.AUTONOMY_PERCEPTION_INTERVAL_TICKS.get());
        this.nextThinkTick = 0L;
        this.planningGeneration = 0L;
        this.planningRequestGeneration = 0L;
        this.planningGoalId = null;
    }

    public void tick() {
        if (shutdown) return;
        localTick++;
        long now = currentTick();
        AutonomyMode mode = getMode();
        if (!SteveConfig.AUTONOMY_ENABLED.get() || mode == AutonomyMode.OFF) return;

        restorePersistedGoal(now);
        leaveUnusedShelter();

        if (stoppedLatch || stateMachine.getCurrentState() == AgentState.PAUSED) {
            return;
        }
        if (mode == AutonomyMode.PROACTIVE) steve.getMemory().getLife().countTick(activeGoal == null);

        if (planningFuture != null) {
            if (planningFuture.isDone()) {
                CompletableFuture<ResponseParser.ParsedResponse> completedFuture = planningFuture;
                planningFuture = null;
                boolean currentRequest = planningRequestGeneration == planningGeneration
                    && activeGoal != null && activeGoal.getId().equals(planningGoalId)
                    && !stoppedLatch && stateMachine.getCurrentState() != AgentState.PAUSED;
                planningGoalId = null;
                if (currentRequest) {
                    try {
                        handlePlanningResult(completedFuture.getNow(null), now);
                    } catch (java.util.concurrent.CancellationException ignored) {
                        // A cancelled request is intentionally discarded.
                    } catch (RuntimeException exception) {
                        handlePlanningResult(null, now);
                    }
                }
            } else {
                return;
            }
        }

        ActionExecutor.ActionStart actionStart = executor.consumeStartedAction();
        if (actionStart != null && activeGoal != null) {
            activeGoal.getProgress().recordAttempt(now);
            Plan currentPlan = getCurrentPlan();
            if (currentPlan != null) currentPlan.markCurrentStepActive(now);
        }
        ActionExecutor.ActionCompletion completion = executor.consumeCompletedAction();
        if (completion != null) {
            handleActionCompletion(completion, now);
        }

        if (stoppedLatch) return;

        if (activeGoal == null) {
            activeGoal = goalQueue.pollNext();
            if (activeGoal == null) {
                if (mode == AutonomyMode.PROACTIVE) maybeCreateOwnGoal(now);
                return;
            }
            SteveMemory memory = steve.getMemory();
            memory.setActiveGoal(activeGoal);
            applyControllerIdentity(activeGoal);
            moveTo(AgentState.OBSERVING, "goal activated");
            sendFeedback("Starting: " + activeGoal.getDescription(), now);
        }

        if (activeGoal.isTerminal()) {
            activeGoal = null;
            moveTo(AgentState.IDLE, "terminal goal drained");
            return;
        }

        if (executor.hasPendingAutonomousTasks()) {
            moveTo(AgentState.EXECUTING, "action runtime owns the current step");
            return;
        }

        if (pendingRecovery != null) {
            applyRecovery(now);
            return;
        }

        if (stateMachine.getCurrentState() == AgentState.EVALUATING) {
            evaluateGoal(now);
            return;
        }

        if (stateMachine.getCurrentState() == AgentState.PAUSED) return;
        if (stateMachine.getCurrentState() == AgentState.BLOCKED) return;

        if (now < nextThinkTick) return;

        moveTo(AgentState.OBSERVING, "refresh before next horizon");
        lastObservation = observationService.capture(steve, activeGoal, null,
            executor.getCurrentActionDescription(), lastActionResult, true);
        startPlanning(now);
    }

    public AgentGoal submitUserGoal(String description, UUID controllerUuid) {
        if (description == null || description.isBlank()) {
            sendFeedback("Please provide a goal.", currentTick());
            return null;
        }
        if (!SteveConfig.AUTONOMY_ENABLED.get() || getMode() == AutonomyMode.OFF) {
            executor.processNaturalLanguageCommand(description, controllerUuid);
            return null;
        }

        long now = currentTick();
        stoppedLatch = false;
        cancelPlanning();
        executor.setControllingPlayerUuid(controllerUuid);
        invalidResponseAttempts = 0;
        UUID interruptedGoal = null;
        // Needs are measured again afterwards, so there is nothing to come back to.
        if (SelfDirection.owns(activeGoal)) dropOwnGoal(now);
        if (activeGoal != null && !activeGoal.isTerminal()) {
            interruptedGoal = activeGoal.getId();
            steve.getMemory().rememberGoal(activeGoal);
            goalQueue.pauseActive(now);
            activeGoal.pause(now);
            executor.stopAutonomousExecution();
        }

        AgentGoal goal = AgentGoal.create(description, GoalOrigin.USER,
            GoalPriority.USER_INTERRUPT,
            null, now, configuredGoalBudget());
        understand(goal);
        skillUse.follow(goal);
        if (controllerUuid != null) goal.putMetadata("controllerUuid", controllerUuid.toString());
        if (interruptedGoal != null) goal.putMetadata("interruptedGoalId", interruptedGoal.toString());
        goalQueue.enqueue(goal);
        activeGoal = goalQueue.pollNext(now);
        if (activeGoal == null) {
            goalQueue.activate(goal, now);
            activeGoal = goal;
        }
        setCurrentPlan(null);
        lastActionResult = null;
        lastFailure = "";
        failureTracker.clear();
        restored = true;
        steve.getMemory().setActiveGoal(goal);
        nextThinkTick = now;
        moveTo(AgentState.OBSERVING, "new user goal");
        sendFeedback("Starting: " + description, now);
        return goal;
    }

    /** Reads what can be verified about an order, such as the item and its quantity. */
    private void understand(AgentGoal goal) {
        localSequence = null;
        var sequence = localGoalPlanner.parseSequence(goal.getDescription(), item -> {
            var id = net.minecraft.resources.Identifier.tryParse(item);
            return id != null && net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(id)
                && com.steve.ai.util.ModApi.item(id) != net.minecraft.world.item.Items.AIR;
        });
        if (sequence.isPresent() && sequence.get().size() == 2
                && sequence.get().stream().noneMatch(LocalGoalPlanner.Request::isBuild)) {
            localSequence = sequence.get();
            goal.putMetadata("localCompound", true);
            goal.putMetadata("localTotalSteps", 2);
            goal.putMetadata("localCompletedSteps", 0);
            goal.setConstraints(GoalConstraints.forItem(localSequence.get(0).item(), localSequence.get(0).quantity()));
        } else {
            goal.setConstraints(constraintsFrom(goal.getDescription()));
        }
    }

    /** Absolute stop. A stopped goal is cancelled and never automatically resumed. */
    public void stop() {
        long now = currentTick();
        stoppedLatch = true;
        cancelPlanning();
        executor.stopAutonomousExecution();
        goalQueue.cancelAll(now);
        steve.getMemory().clearPersistedGoals();
        if (activeGoal != null) {
            activeGoal.cancel(now);
            steve.getMemory().recordGoalOutcome(activeGoal, "cancelled by stop", now);
        }
        activeGoal = null;
        setCurrentPlan(null);
        steve.getMemory().clearActiveGoal();
        moveTo(AgentState.IDLE, "absolute stop");
        sendFeedback("Stopped. The cancelled goal will not resume automatically.", now);
    }

    public void pause() {
        long now = currentTick();
        AgentGoal pausedGoal = activeGoal != null ? activeGoal : goalQueue.getActive();
        if (pausedGoal == null && goalQueue.getPendingGoals().isEmpty()) return;
        cancelPlanning();
        if (pausedGoal != null && !pausedGoal.isTerminal()) {
            pausedGoal.pause(now);
        }
        goalQueue.pauseAll(now);
        executor.stopAutonomousExecution();
        if (pausedGoal != null) {
            steve.getMemory().setActiveGoal(pausedGoal);
        } else {
            prepareForSave();
        }
        moveTo(AgentState.PAUSED, "user pause");
        sendFeedback(pausedGoal == null ? "Paused queued goals." : "Paused: " + pausedGoal.getDescription(), now);
    }

    public void resume() {
        long now = currentTick();
        stoppedLatch = false;
        AgentGoal goal = activeGoal != null ? activeGoal : steve.getMemory().getActiveGoal();
        if (goal != null && !goal.isTerminal() && goalQueue.find(goal.getId()) == null) {
            goalQueue.enqueue(goal);
        }
        goalQueue.resumeAll(now);
        if (goal == null && goalQueue.isEmpty()) return;
        activeGoal = null;
        nextThinkTick = now;
        moveTo(AgentState.OBSERVING, "user resume");
    }

    public void cancelGoal() {
        stop();
    }

    /** Replaces the planner before the first autonomous request, primarily for deterministic tests. */
    public void setPlanner(AutonomyPlanner planner) {
        if (planningFuture != null && !planningFuture.isDone()) {
            throw new IllegalStateException("Cannot replace an in-flight planner");
        }
        this.planner = planner;
    }

    public AutonomyMode getMode() {
        if (!SteveConfig.AUTONOMY_ENABLED.get()) return AutonomyMode.OFF;
        SteveMemory memory = steve.getMemory();
        AutonomyMode override = memory == null ? null : memory.getAutonomyModeOverride();
        if (override != null) return override;
        return AutonomyMode.parse(SteveConfig.AUTONOMY_MODE.get());
    }

    /** Restart may restore only auto-resumable goals; BLOCKED stays blocked. */
    static boolean canRestoreAsActive(AgentGoal persisted) {
        return persisted != null && persisted.canAutoResume();
    }

    public AgentState getState() { return stateMachine.getCurrentState(); }
    public AgentGoal getActiveGoal() { return activeGoal != null ? activeGoal : goalQueue.getActive(); }
    public GoalQueue getGoalQueue() { return goalQueue; }
    public Plan getCurrentPlan() { return steve.getMemory().getActivePlan(); }
    public ObservationSnapshot getLastObservation() { return lastObservation; }
    public ActionResult getLastActionResult() { return lastActionResult; }
    public String getLastFailure() { return lastFailure; }
    public boolean isPlanning() { return planningFuture != null && !planningFuture.isDone(); }
    public boolean isStopped() { return stoppedLatch; }
    public int getLlmCallsUsed() {
        AgentGoal goal = getActiveGoal();
        return goal == null ? 0 : goal.getBudget().getLlmCalls();
    }
    public int getReplansUsed() {
        AgentGoal goal = getActiveGoal();
        return goal == null ? 0 : goal.getReplanCount();
    }
    public String getStatusSummary() {
        AgentGoal goal = getActiveGoal();
        return "mode=" + getMode() + ", state=" + getState()
            + ", goal=" + (goal == null ? "none" : goal.getDescription())
            + ", plan=" + (getCurrentPlan() == null ? "none" : getCurrentPlan().getProgress())
            + ", queued=" + goalQueue.size()
            + ", replans=" + getReplansUsed()
            + ", llmCalls=" + getLlmCallsUsed()
            + (getMode() == AutonomyMode.PROACTIVE
                ? ", needs=[" + NeedScores.of(NeedSensor.read(steve)).summary() + "]" : "")
            + ", lastFailure=" + lastFailure;
    }

    public void prepareForSave() {
        SteveMemory memory = steve.getMemory();
        AgentGoal goal = activeGoal != null ? activeGoal : goalQueue.getActive();
        if (goal != null && !goal.isTerminal()) {
            memory.setActiveGoal(goal);
        }
        for (AgentGoal pending : goalQueue.getPendingGoals()) {
            memory.rememberGoal(pending);
        }
        for (AgentGoal paused : goalQueue.getPausedGoals()) {
            memory.rememberGoal(paused);
        }
    }

    /** Drops what only makes sense for this body and saves the rest for the next one. */
    public void prepareForDeath() {
        if (SelfDirection.owns(activeGoal)) dropOwnGoal(currentTick());
        shutdown();
    }

    public void shutdown() {
        shutdown = true;
        cancelPlanning();
        if (activeGoal != null && !activeGoal.isTerminal()) {
            activeGoal.pause(currentTick());
            steve.getMemory().setActiveGoal(activeGoal);
        }
        prepareForSave();
        executor.stopAutonomousExecution();
        observationService.clear();
    }

    private void cancelPlanning() {
        planningGeneration++;
        if (planningFuture != null) planningFuture.cancel(true);
        planningFuture = null;
        planningGoalId = null;
        planningRequestGeneration = planningGeneration;
    }

    private void restorePersistedGoal(long now) {
        if (restored) return;
        restored = true;
        Plan checkpoint = steve.getMemory().getActivePlan();
        if (checkpoint != null) {
            // A persisted plan is diagnostic only. Never restore an in-flight mutation or
            // transfer its task queue back to ActionExecutor after a restart.
            steve.getMemory().addAction("Restart checkpoint (not resumed): " + checkpoint.toSummary());
            steve.getMemory().clearActivePlan();
        }
        AgentGoal persisted = steve.getMemory().getActiveGoal();
        for (AgentGoal pending : steve.getMemory().getPersistedGoals()) {
            if (persisted == null || !pending.getId().equals(persisted.getId())) {
                goalQueue.enqueue(pending);
            }
        }
        if (persisted != null && !persisted.isTerminal()) {
            if (!canRestoreAsActive(persisted)) {
                steve.getMemory().rememberGoal(persisted);
                steve.getMemory().clearActiveGoal();
                moveTo(AgentState.IDLE, "blocked goal is not auto-resumed");
                return;
            }
            if (persisted.getStatus() == GoalStatus.PAUSED) {
                activeGoal = persisted;
                applyControllerIdentity(activeGoal);
                moveTo(AgentState.PAUSED, "restored paused goal");
                return;
            }
            persisted.pause(now);
            goalQueue.activate(persisted, now);
            activeGoal = persisted;
            applyControllerIdentity(activeGoal);
            sendFeedback("Resuming safely after restart: " + persisted.getDescription(), now);
        }
    }

    private void startPlanning(long now) {
        if (planningFuture != null || activeGoal == null) return;
        if (SelfDirection.owns(activeGoal)) {
            planOwnGoal(now);
            return;
        }
        if (createLocalPlan(now) || createSkillPlan(now)) return;
        if (!activeGoal.getBudget().canCallLlm()
                || activeGoal.getBudget().getLlmCalls() >= SteveConfig.AUTONOMY_MAX_LLM_CALLS_PER_GOAL.get()) {
            blockGoal("No supported local plan; LLM call budget exhausted", now);
            return;
        }

        AutonomyPlanner selectedPlanner = planner;
        if (selectedPlanner == null) {
            selectedPlanner = injectedPlanner;
            if (selectedPlanner == null) {
                try {
                    selectedPlanner = new TaskPlanner();
                } catch (RuntimeException exception) {
                    blockGoal("LLM planner unavailable", now);
                    return;
                }
            }
            planner = selectedPlanner;
        }

        SteveMemory memory = steve.getMemory();
        PlanningContext context = new PlanningContext(
            activeGoal,
            null,
            lastObservation,
            lastObservation == null ? List.of() : lastObservation.getRelevantMemory(),
            memory.getRecentActions(8),
            lastActionResult == null ? "" : formatResult(lastActionResult),
            failureTracker.failedApproaches(),
            SteveConfig.AUTONOMY_MAX_PLAN_HORIZON.get(),
            SteveConfig.AUTONOMY_MAX_LLM_CALLS_PER_GOAL.get() - activeGoal.getBudget().getLlmCalls(),
            SteveConfig.AUTONOMY_MAX_REPLANS_PER_GOAL.get() - activeGoal.getReplanCount());

        if (getMode() == AutonomyMode.PROACTIVE && !memory.getNeeds().tryUseLlmCall(gameDay(),
                SteveConfig.AUTONOMY_MAX_LLM_CALLS_PER_DAY.get())) {
            blockGoal("Daily LLM call budget exhausted", now);
            return;
        }
        activeGoal.getBudget().recordLlmCall();
        memory.getLife().countLlmCall();
        planningRequestGeneration = planningGeneration;
        planningGoalId = activeGoal.getId();
        moveTo(AgentState.PLANNING, "request bounded horizon");
        try {
            planningFuture = selectedPlanner.plan(context);
        } catch (RuntimeException exception) {
            planningFuture = CompletableFuture.completedFuture(null);
        }
        nextThinkTick = now + SteveConfig.AUTONOMY_THINK_COOLDOWN_TICKS.get();
    }

    private Plan newPlan(long now) {
        return new Plan(activeGoal.getId(), activeGoal.getDescription(),
            executor.getControllingPlayerUuid(), steve.getUUID(),
            SteveConfig.AUTONOMY_MAX_RETRIES_PER_STEP.get(),
            SteveConfig.AUTONOMY_MAX_REPLANS_PER_GOAL.get(),
            SteveConfig.AUTONOMY_MAX_LLM_CALLS_PER_GOAL.get(), 0, now);
    }

    /** Reuses a plan that worked before for the same goal. Its tasks are checked like new ones. */
    private boolean createSkillPlan(long now) {
        List<Task> steps = skillUse.recall(activeGoal);
        if (steps.isEmpty() || !originAllowsTasks(activeGoal, steps)) return false;
        Plan plan = newPlan(now);
        plan.loadHorizon(steps, "Known way: " + activeGoal.getDescription(), "learned skill", now);
        setCurrentPlan(plan);
        executor.acceptAutonomousPlan(plan);
        moveTo(AgentState.EXECUTING, "learned skill accepted");
        sendFeedback("I know how to do this: " + activeGoal.getDescription(), now);
        return true;
    }

    // ── Self-direction ──────────────────────────────────────────────

    /** Plans the next short horizon of a self-created goal. Never falls back to the LLM. */
    private void planOwnGoal(long now) {
        SelfDirection.Step step = selfDirection.next(activeGoal, now);
        switch (step.verdict()) {
            case DONE -> completeGoal(step.reason(), now);
            case STUCK -> blockGoal(step.reason(), now);
            case DROP -> dropOwnGoal(now);
            case ACT -> {
                if (!originAllowsTasks(activeGoal, step.tasks())) {
                    blockGoal("The server does not let me do that on my own", now);
                    return;
                }
                Plan plan = newPlan(now);
                plan.loadHorizon(step.tasks(), "Local plan: " + activeGoal.getDescription(), "own initiative", now);
                setCurrentPlan(plan);
                executor.acceptAutonomousPlan(plan);
                moveTo(AgentState.EXECUTING, "own plan accepted");
            }
        }
    }

    private void maybeCreateOwnGoal(long now) {
        if ((localTick + steve.getId()) % SteveConfig.NEED_INTERVAL_TICKS.get() != 0) return;
        NeedsMemory memory = steve.getMemory().getNeeds();
        if (!memory.hasHomeIn(dimension())) memory.setHome(steve.blockPosition(), dimension());
        AgentGoal goal = selfDirection.propose(now, configuredGoalBudget());
        if (goal == null) return;
        failureTracker.clear();
        if (goal.getOrigin() == GoalOrigin.USER) understand(goal);
        goalQueue.enqueue(goal);
    }

    /** Ends a self-created goal without a verdict, because something more important came up. */
    private void dropOwnGoal(long now) {
        activeGoal.cancel(now);
        goalQueue.cancel(activeGoal.getId(), now);
        steve.getMemory().removeGoal(activeGoal.getId());
        steve.getMemory().clearActiveGoal();
        executor.stopAutonomousExecution();
        setCurrentPlan(null);
        pendingRecovery = null;
        activeGoal = null;
        moveTo(AgentState.IDLE, "own goal dropped");
    }

    /** Frees Steve from walls that outlived their goal, for example after a restart. */
    private void leaveUnusedShelter() {
        if (steve.getMemory().getNeeds().hasShelter() && !executor.isRunning("shelter")
                && NeedGoal.needOf(activeGoal) != Need.SHELTER) Shelter.open(steve);
    }

    /** A reaction needs the body now. The goal stays active and is planned again afterwards. */
    void interruptForReflex() {
        if (!executor.hasPendingAutonomousTasks()) return;
        executor.stopAutonomousExecution();
        setCurrentPlan(null);
        nextThinkTick = currentTick();
        skillUse.interrupted(activeGoal);
        moveTo(AgentState.OBSERVING, "interrupted by a reflex");
    }

    /** True while Steve works on something nobody ordered. */
    public boolean isSelfDirected() {
        return activeGoal != null
            && (activeGoal.getOrigin() == GoalOrigin.AUTONOMOUS || activeGoal.getOrigin() == GoalOrigin.MAINTENANCE);
    }

    /** On his own initiative Steve takes only natural blocks near home. Orders are not restricted here. */
    public boolean mayTake(BlockPos position) {
        return mayDig(position) && !(isSelfDirected() && (steve.getMemory().getNeeds().isUnreachable(position)
            || !Approach.isWithinReach(steve.level(), position)));
    }

    /** Like {@link #mayTake}, for blocks that are merely in the way. */
    public boolean mayDig(BlockPos position) {
        return !isSelfDirected() || !(steve.level() instanceof ServerLevel level)
            || NeedSensor.mayTake(steve, level, position);
    }

    /** On his own initiative Steve hunts only wild food animals near home. */
    public boolean mayAttack(LivingEntity entity) {
        return !isSelfDirected() || !(steve.level() instanceof ServerLevel level)
            || NeedSensor.mayHunt(steve, level, entity);
    }

    /** Applies a player's choice of mode. PROACTIVE makes the current position home. */
    public void setMode(AutonomyMode mode) {
        steve.getMemory().setAutonomyModeOverride(mode);
        if (mode == AutonomyMode.PROACTIVE) {
            stoppedLatch = false;
            selfDirection.forgetFailures();
            steve.getMemory().getNeeds().setHome(steve.blockPosition(), dimension());
        } else if (SelfDirection.owns(activeGoal)) {
            dropOwnGoal(currentTick());
        }
        if (mode == AutonomyMode.OFF) executor.stopAutonomousExecution();
    }

    private long gameDay() {
        return steve.level().getGameTime() / 24_000L;
    }

    private boolean createLocalPlan(long now) {
        if (!SteveConfig.AUTONOMY_LOCAL_PLANNING.get()
                && activeGoal.getOrigin() != GoalOrigin.PREREQUISITE) return false;
        GoalConstraints constraints = activeGoal.getConstraints();
        if (constraints.requireDelivery() || constraints.targetPlayerUuid() != null
                || constraints.targetPosition() != null || !constraints.targetBlock().isBlank()
                || !constraints.allowExploration()) return false;
        var request = parseLocalRequest(activeGoal.getDescription());
        LocalGoalPlanner.Request local;
        boolean isSequence = localSequence != null && !localSequence.isEmpty();
        if (request.isEmpty() && isSequence) {
            int done = metadataInt(activeGoal, "localCompletedSteps", 0);
            local = localSequence.get(Math.min(done, localSequence.size() - 1));
        } else if (request.isEmpty()) {
            return false;
        } else {
            local = request.get();
        }
        if (local.isBuild()) {
            if (!constraints.targetItem().isBlank() || constraints.targetPosition() != null) return false;
            Task buildTask = local.task(0);
            if (!originAllowsTasks(activeGoal, List.of(buildTask))) {
                blockGoal("The goal origin is not authorized for the requested action", now);
                return true;
            }
            Plan buildPlan = newPlan(now);
            buildPlan.loadHorizon(List.of(buildTask), "Local plan: " + activeGoal.getDescription(),
                "verified structure command", now);
            setCurrentPlan(buildPlan);
            executor.acceptAutonomousPlan(buildPlan);
            moveTo(AgentState.EXECUTING, "local plan accepted");
            sendFeedback("Working locally: " + activeGoal.getDescription(), now);
            return true;
        }
        // Respect explicitly supplied constraints rather than overwriting a different objective.
        if (!constraints.targetItem().isBlank()
                && (!normalizeItemId(constraints.targetItem()).equals(local.item())
                    || constraints.targetQuantity() != local.quantity())) return false;
        activeGoal.setConstraints(GoalConstraints.forItem(local.item(), local.quantity()));
        Task task = local.task(countItem(local.item()));
        List<Task> horizon = new ArrayList<>();
        horizon.add(task);
        if (!originAllowsTasks(activeGoal, horizon)) {
            blockGoal("The goal origin is not authorized for the requested action", now);
            return true;
        }
        if (task.getIntParameter("quantity", 0) == 0 && !isSequence) {
            completeGoal("Inventory quantity verified before planning", now);
            return true;
        }
        Plan currentPlan = newPlan(now);
        currentPlan.loadHorizon(horizon, "Local plan: " + activeGoal.getDescription(),
            "verified item and inventory deficit", now);
        setCurrentPlan(currentPlan);
        executor.acceptAutonomousPlan(currentPlan);
        moveTo(AgentState.EXECUTING, "local plan accepted");
        sendFeedback("Working locally: " + activeGoal.getDescription(), now);
        return true;
    }

    private java.util.Optional<LocalGoalPlanner.Request> parseLocalRequest(String description) {
        return localGoalPlanner.parse(description, item -> {
            var id = net.minecraft.resources.Identifier.tryParse(item);
            return id != null && net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(id)
                && com.steve.ai.util.ModApi.item(id)
                    != net.minecraft.world.item.Items.AIR;
        });
    }

    private GoalConstraints constraintsFrom(String description) {
        return parseLocalRequest(description)
            // A structure is not an item, so there is no inventory quantity to verify.
            .map(request -> request.isBuild() ? GoalConstraints.empty()
                : GoalConstraints.forItem(request.item(), request.quantity()))
            .orElseGet(() -> GoalConstraints.fromDescription(description));
    }

    private static String normalizeItemId(String item) {
        String normalized = item.toLowerCase(java.util.Locale.ROOT).replace(' ', '_');
        return normalized.contains(":") ? normalized : "minecraft:" + normalized;
    }

    private int countItem(String item) {
        var id = net.minecraft.resources.Identifier.tryParse(normalizeItemId(item));
        if (id == null) return 0;
        return steve.getSteveInventory().count(com.steve.ai.util.ModApi.item(id));
    }

    private void handlePlanningResult(ResponseParser.ParsedResponse response, long now) {
        if (response == null) {
            invalidResponseAttempts++;
            lastActionResult = ActionResult.failure(ActionResult.ERROR_LLM_INVALID,
                "Planner returned no valid bounded response").build();
            lastFailure = lastActionResult.getMessage();
            if (invalidResponseAttempts > 2) {
                blockGoal("LLM output remained invalid after bounded retries", now);
            } else {
                moveTo(AgentState.RECOVERING, "invalid LLM output");
                pendingRecovery = RecoveryDecision.replan("Invalid LLM output", Map.of());
            }
            return;
        }
        invalidResponseAttempts = 0;
        lastSummary = response.getSummary();

        if (response.getDecision() == ResponseParser.Decision.BLOCKED
                || response.getDecision() == ResponseParser.Decision.ASK_USER
                || "blocked".equals(response.getGoalStatus())) {
            blockGoal(response.getSummary().isBlank() ? "Planner reported no safe strategy" : response.getSummary(), now);
            return;
        }

        if (response.getDecision() == ResponseParser.Decision.COMPLETE) {
            GoalEvaluator.Evaluation evaluation = goalEvaluator.evaluate(activeGoal, steve,
                steve.blockPosition(), lastActionResult, true);
            if (evaluation.status() == GoalEvaluator.Status.COMPLETE) {
                completeGoal(evaluation.reason(), now);
                return;
            }
            if (response.getTasks().isEmpty()) {
                pendingRecovery = RecoveryDecision.replan("Planner claimed completion without deterministic proof", Map.of());
                moveTo(AgentState.RECOVERING, "unverified completion");
                return;
            }
        }

        if (response.getTasks().isEmpty()) {
            pendingRecovery = RecoveryDecision.replan("Planner returned an empty action horizon", Map.of());
            moveTo(AgentState.RECOVERING, "empty horizon");
            return;
        }
        if (!originAllowsTasks(activeGoal, response.getTasks())) {
            blockGoal("The goal origin is not authorized for the requested action", now);
            return;
        }

        Plan currentPlan = newPlan(now);
        currentPlan.loadHorizon(response.getTasks(), response.getSummary(), "new observation", now);
        setCurrentPlan(currentPlan);
        executor.acceptAutonomousPlan(currentPlan);
        moveTo(AgentState.EXECUTING, "horizon accepted");
    }

    private boolean originAllowsTasks(AgentGoal goal, List<Task> tasks) {
        if (goal == null || goal.getOrigin() == GoalOrigin.USER
                || goal.getOrigin() == GoalOrigin.COLLABORATION) {
            return true;
        }
        for (Task task : tasks) {
            String action = task.getAction();
            boolean allowed = switch (goal.getOrigin()) {
                case PREREQUISITE, RECOVERY -> switch (action) {
                    case "craft", "smelt", "gather", "mine", "search_resource", "pathfind",
                        "equip_item", "withdraw_item", "pickup_item", "local" -> true;
                    default -> false;
                };
                case MAINTENANCE, AUTONOMOUS ->
                    AutonomousActions.parse(SteveConfig.AUTONOMOUS_ACTIONS.get()).contains(action);
                default -> true;
            };
            if (!allowed) return false;
        }
        return true;
    }

    private void handleActionCompletion(ActionExecutor.ActionCompletion completion, long now) {
        if (activeGoal == null) return;
        lastActionResult = completion.result();
        lastFailure = completion.result().isSuccess() ? "" : completion.result().getMessage();
        steve.getMemory().addEpisode(new EpisodicMemoryEntry(activeGoal.getId(),
            completion.task() == null ? "unknown" : completion.task().getAction(),
            completion.result().isSuccess() ? "success" : completion.result().getErrorCode(),
            completion.result().getMessage(), dimension(), steve.blockPosition(), now));
        steve.getMemory().addAction(completion.description());

        if (completion.result().isSuccess()) {
            activeGoal.getBudget().recordProgress();
            if (SelfDirection.owns(activeGoal)) selfDirection.onTaskDone(activeGoal, completion.task());
            skillUse.succeeded(activeGoal, completion.task());
            Object actionType = completion.result().getObservation("actionType");
            Object killedValue = completion.result().getObservation("targetsKilled");
            if ("combat".equals(actionType) && killedValue instanceof Number killed
                    && killed.intValue() > 0) {
                GoalProgress progress = activeGoal.getProgress();
                int target = activeGoal.getConstraints().targetQuantity() > 0
                    ? activeGoal.getConstraints().targetQuantity() : 1;
                progress.record(progress.getCompletedUnits() + killed.intValue(), target, now);
            }
            Plan currentPlan = getCurrentPlan();
            if (currentPlan != null) {
                currentPlan.recordCurrentStepResult(completion.result(), now);
                currentPlan.advanceToNextTask(now);
            }
            if (localSequence != null && !localSequence.isEmpty()
                    && completion.result() != null && completion.result().isSuccess()) {
                int done = metadataInt(activeGoal, "localCompletedSteps", 0) + 1;
                activeGoal.putMetadata("localCompletedSteps", done);
                if (done < localSequence.size()) {
                    LocalGoalPlanner.Request next = localSequence.get(done);
                    activeGoal.setConstraints(GoalConstraints.forItem(next.item(), next.quantity()));
                    setCurrentPlan(null);
                    moveTo(AgentState.OBSERVING, "next local sequence step " + done);
                    return;
                }
            }
            moveTo(AgentState.EVALUATING, "action completed; verify progress");
            GoalEvaluator.Evaluation evaluation = goalEvaluator.evaluate(activeGoal, steve,
                steve.blockPosition(), completion.result(), !executor.hasPendingAutonomousTasks());
            if (evaluation.status() == GoalEvaluator.Status.COMPLETE) {
                completeGoal(evaluation.reason(), now);
            } else if (!executor.hasPendingAutonomousTasks()) {
                moveTo(AgentState.EVALUATING, "horizon step succeeded");
            }
            return;
        }

        if (completion.result().getErrorCode() == null
                || !ActionResult.ERROR_PROTECTED.equals(completion.result().getErrorCode())) {
            activeGoal.getBudget().recordFailure();
        }
        if (ActionResult.ERROR_PROTECTED.equals(completion.result().getErrorCode())) {
            steve.getMemory().rememberWorldFact(new WorldFact(WorldFact.Kind.PROTECTED,
                completion.task() == null ? "unknown" : completion.task().getAction(),
                dimension(), steve.blockPosition(), now, 1.0, 0L, Map.of("message", completion.result().getMessage())));
        }
        executor.stopAutonomousExecution();
        setCurrentPlan(null);
        moveTo(AgentState.RECOVERING, "action result requires evaluation");
        pendingRecovery = recoveryEngine.decide(activeGoal, completion.task(), completion.result(),
            failureTracker, steve.blockPosition());
        skillUse.failed(activeGoal);
        if (!SelfDirection.owns(activeGoal)) {
            sendFailureFeedback(completion.result(), now);
        } else {
            selfDirection.onTaskFailed(activeGoal, completion.task(), completion.result());
            // The local planners derive prerequisites themselves; every failure just means looking again.
            // Trying five different trees is not the same failure five times; the budget below ends it.
            if (!isRefusal(completion.result())) {
                pendingRecovery = RecoveryDecision.replan(completion.result().getMessage(), Map.of());
            }
        }
        if (activeGoal.getBudget().getConsecutiveFailures()
                >= SteveConfig.AUTONOMY_MAX_CONSECUTIVE_FAILURES.get()) {
            pendingRecovery = RecoveryDecision.blocked("Consecutive failure budget exhausted");
        }
    }

    private static boolean isRefusal(ActionResult result) {
        return ActionResult.ERROR_VALIDATION.equals(result.getErrorCode())
            || ActionResult.ERROR_PERMISSION_DENIED.equals(result.getErrorCode());
    }

    private void evaluateGoal(long now) {
        GoalEvaluator.Evaluation evaluation = goalEvaluator.evaluate(activeGoal, steve,
            steve.blockPosition(), lastActionResult, true);
        if (evaluation.status() == GoalEvaluator.Status.COMPLETE) {
            completeGoal(evaluation.reason(), now);
            return;
        }
        skillUse.failed(activeGoal);
        moveTo(AgentState.OBSERVING, "goal remains incomplete");
        observationService.clear();
        nextThinkTick = now;
    }

    private void applyRecovery(long now) {
        RecoveryDecision decision = pendingRecovery;
        pendingRecovery = null;
        if (activeGoal == null || decision == null) return;

        switch (decision.kind()) {
            case RETRY -> {
                if (decision.retryTask() == null) {
                    moveTo(AgentState.OBSERVING, "retry lacks a task");
                    return;
                }
                Plan retryPlan = newPlan(now);
                retryPlan.loadHorizon(List.of(decision.retryTask()), "Retrying with the same bounded task", "deterministic recovery", now);
                setCurrentPlan(retryPlan);
                executor.acceptAutonomousPlan(retryPlan);
                moveTo(AgentState.EXECUTING, "deterministic retry");
            }
            case PREREQUISITE -> createPrerequisite(decision.prerequisiteDescription(), now);
            case REPLAN -> {
                if (activeGoal.getReplanCount() >= SteveConfig.AUTONOMY_MAX_REPLANS_PER_GOAL.get()) {
                    blockGoal("Replan budget exhausted", now);
                } else {
                    activeGoal.incrementReplan();
                    moveTo(AgentState.OBSERVING, "deterministic recovery requests a new observation");
                    observationService.clear();
                    nextThinkTick = now;
                }
            }
            case PAUSE -> {
                activeGoal.pause(now);
                steve.getMemory().setActiveGoal(activeGoal);
                moveTo(AgentState.PAUSED, decision.reason());
                sendFeedback("Paused: " + decision.reason(), now);
            }
            case BLOCKED -> blockGoal(decision.reason(), now);
        }
    }

    private void createPrerequisite(String description, long now) {
        AgentGoal parent = activeGoal;
        int depth;
        try {
            depth = Integer.parseInt(String.valueOf(parent.getMetadata().getOrDefault("prerequisiteDepth", "0")));
        } catch (NumberFormatException exception) {
            blockGoal("Invalid prerequisite depth", now);
            return;
        }
        if (depth < 0 || depth >= 8) {
            blockGoal("Prerequisite depth limit reached", now);
            return;
        }
        // Recovery quantities describe additional ingredients, while goals describe inventory totals.
        var additional = parseLocalRequest(description);
        if (additional.isPresent()) {
            var request = additional.get();
            long total = (long) countItem(request.item()) + request.quantity();
            if (total > 2048) {
                blockGoal("Prerequisite quantity exceeds local planning limit", now);
                return;
            }
            description = request.action() + " " + total + " " + request.item();
        }
        description = refinePrerequisite(description);
        Object missing = lastActionResult == null ? null : lastActionResult.getObservation("missing_item");
        if (missing != null) parent.putMetadata(RetryPolicy.MISSING_ITEM, missing);
        skillUse.forget();
        steve.getMemory().rememberGoal(parent);
        goalQueue.pauseActive(now);
        parent.pause(now);
        executor.stopAutonomousExecution();
        AgentGoal prerequisite = AgentGoal.create(description, GoalOrigin.PREREQUISITE,
            GoalPriority.PREREQUISITE, parent.getId(), now, configuredGoalBudget());
        prerequisite.setConstraints(constraintsFrom(description));
        prerequisite.putMetadata("parentDescription", parent.getDescription());
        prerequisite.putMetadata("prerequisiteDepth", depth + 1);
        Object controllerUuid = parent.getMetadata().get("controllerUuid");
        if (controllerUuid != null) {
            prerequisite.putMetadata("controllerUuid", controllerUuid);
        }
        goalQueue.enqueue(prerequisite);
        activeGoal = null;
        setCurrentPlan(null);
        steve.getMemory().setActiveGoal(prerequisite);
        moveTo(AgentState.OBSERVING, "created prerequisite goal");
        sendFeedback("I need a prerequisite first: " + description, now);
    }

    private String refinePrerequisite(String description) {
        if (description == null || !(steve.level() instanceof ServerLevel level)
                || !description.toLowerCase(java.util.Locale.ROOT).startsWith("gather ")) {
            return description;
        }
        GoalConstraints constraints = constraintsFrom(description);
        String item = constraints.targetItem();
        if (item.isBlank() || level.getServer() == null) return description;
        String normalized = item.contains(":") ? item : "minecraft:" + item;
        net.minecraft.resources.Identifier target =
            net.minecraft.resources.Identifier.tryParse(normalized);
        if (target == null) return description;
        net.minecraft.world.item.Item targetItem =
            com.steve.ai.util.ModApi.item(target);
        if (targetItem == net.minecraft.world.item.Items.AIR) return description;
        boolean craftable = level.getServer().getRecipeManager().getRecipes().stream()
            .anyMatch(recipe -> recipe.value().getType() == net.minecraft.world.item.crafting.RecipeType.CRAFTING
                && com.steve.ai.crafting.ModernRecipes.resultOf(recipe.value()).is(targetItem));
        return craftable ? "Craft " + constraints.targetQuantity() + " " + item : description;
    }

    private void completeGoal(String reason, long now) {
        if (activeGoal == null) return;
        UUID parentId = activeGoal.getParentGoalId();
        String interruptedId = stringMetadata(activeGoal, "interruptedGoalId");
        String description = activeGoal.getDescription();
        UUID completedId = activeGoal.getId();
        activeGoal.complete(now);
        if (SelfDirection.owns(activeGoal)) selfDirection.onCompleted(activeGoal);
        skillUse.completed(activeGoal);
        steve.getMemory().getLife().countGoal(true);
        steve.getMemory().removeGoal(completedId);
        steve.getMemory().recordGoalOutcome(activeGoal, "completed: " + reason, now);
        steve.getMemory().clearActiveGoal();
        executor.stopAutonomousExecution();
        setCurrentPlan(null);
        sendFeedback("Done: " + description, now);
        activeGoal = null;
        moveTo(AgentState.COMPLETED, "goal verified");
        moveTo(AgentState.IDLE, "ready for the next goal");
        if (parentId != null) goalQueue.resume(parentId, now);
        if (interruptedId != null) {
            try { goalQueue.resume(UUID.fromString(interruptedId), now); }
            catch (IllegalArgumentException ignored) { }
        }
    }

    private void blockGoal(String reason, long now) {
        if (activeGoal == null) return;
        activeGoal.block(reason, now);
        lastFailure = reason;
        steve.getMemory().getLife().countGoal(false);
        if (SelfDirection.owns(activeGoal)) {
            // It comes back by itself; keeping the goal would only crowd out the player's goals.
            selfDirection.onBlocked(activeGoal, now);
            goalQueue.cancel(activeGoal.getId(), now);
            steve.getMemory().removeGoal(activeGoal.getId());
        } else {
            RetryPolicy.markBlocked(activeGoal, steve.level().getGameTime());
            goalQueue.remove(activeGoal.getId());
            steve.getMemory().rememberGoal(activeGoal);
        }
        steve.getMemory().recordGoalOutcome(activeGoal, "blocked: " + reason, now);
        UUID parentId = activeGoal.getParentGoalId();
        if (parentId != null) {
            AgentGoal parent = goalQueue.find(parentId);
            if (parent != null && !parent.isTerminal()) {
                String parentReason = "Prerequisite blocked: " + reason;
                parent.block(parentReason, now);
                RetryPolicy.markBlocked(parent, steve.level().getGameTime());
                goalQueue.remove(parentId);
                steve.getMemory().rememberGoal(parent);
                steve.getMemory().recordGoalOutcome(parent, "blocked: " + parentReason, now);
            }
        }
        steve.getMemory().clearActiveGoal();
        executor.stopAutonomousExecution();
        setCurrentPlan(null);
        sendFeedback("I couldn't continue safely: " + reason, now);
        activeGoal = null;
        moveTo(AgentState.BLOCKED, reason);
    }

    private void sendFailureFeedback(ActionResult result, long now) {
        String code = result.getErrorCode() == null ? "unknown" : result.getErrorCode();
        String message = switch (code) {
            case ActionResult.ERROR_PATHING -> "That route is blocked; I'm trying another approach.";
            case ActionResult.ERROR_PROTECTED -> "I couldn't continue because the area is protected.";
            case ActionResult.ERROR_RESOURCE -> "I need another prerequisite before continuing.";
            default -> "The last step failed; I'm checking the world again.";
        };
        sendFeedback(message, now);
    }

    private void sendFeedback(String message, long now) {
        if (message == null || message.isBlank() || !SteveConfig.ENABLE_CHAT_RESPONSES.get()) return;
        if (lastFeedbackTick != Long.MIN_VALUE
                && message.equals(lastFeedback) && now - lastFeedbackTick < 40) return;
        if (lastFeedbackTick != Long.MIN_VALUE && now - lastFeedbackTick < 20) return;
        lastFeedback = message;
        lastFeedbackTick = now;
        steve.sendFeedback(message);
    }

    private GoalBudget configuredGoalBudget() {
        return GoalBudget.fromConfiguredLimits(
            SteveConfig.AUTONOMY_MAX_RETRIES_PER_STEP.get(),
            SteveConfig.AUTONOMY_MAX_REPLANS_PER_GOAL.get(),
            SteveConfig.AUTONOMY_MAX_LLM_CALLS_PER_GOAL.get(),
            SteveConfig.AUTONOMY_MAX_CONSECUTIVE_FAILURES.get(),
            SteveConfig.AUTONOMY_MAX_REPEATED_FAILURE_FINGERPRINT.get());
    }

    private void moveTo(AgentState target, String reason) {
        if (target == null || stateMachine.getCurrentState() == target) return;
        if (!stateMachine.transitionTo(target, reason)) {
            stateMachine.forceTransition(target, reason);
        }
    }

    private void applyControllerIdentity(AgentGoal goal) {
        if (goal == null) return;
        Object value = goal.getMetadata().get("controllerUuid");
        UUID controllerUuid = null;
        if (value != null) {
            try {
                controllerUuid = UUID.fromString(String.valueOf(value));
            } catch (IllegalArgumentException ignored) {
                // Invalid persisted controller metadata fails closed to the owner/preferred player.
            }
        }
        executor.setControllingPlayerUuid(controllerUuid);
    }

    private long currentTick() {
        if (steve.level() instanceof ServerLevel level && level.getServer() != null) {
            return level.getServer().getTickCount();
        }
        return localTick;
    }

    private String dimension() {
        return steve.level() instanceof ServerLevel level
            ? level.dimension().identifier().toString() : "unknown";
    }

    private static String formatResult(ActionResult result) {
        return (result.getErrorCode() == null ? "success" : result.getErrorCode()) + ": " + result.getMessage();
    }

    private static String stringMetadata(AgentGoal goal, String key) {
        Object value = goal.getMetadata().get(key);
        return value == null ? null : String.valueOf(value);
    }

    private static int metadataInt(AgentGoal goal, String key, int fallback) {
        String value = stringMetadata(goal, key);
        if (value == null) return fallback;
        try { return Integer.parseInt(value); } catch (NumberFormatException e) { return fallback; }
    }

    private void setCurrentPlan(Plan plan) {
        if (plan == null) {
            steve.getMemory().clearActivePlan();
        } else {
            steve.getMemory().setActivePlan(plan);
        }
    }
}
