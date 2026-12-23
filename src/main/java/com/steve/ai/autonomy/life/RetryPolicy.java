package com.steve.ai.autonomy.life;

import com.steve.ai.autonomy.AgentGoal;
import com.steve.ai.autonomy.GoalBudget;
import com.steve.ai.autonomy.GoalOrigin;
import com.steve.ai.autonomy.GoalStatus;
import com.steve.ai.autonomy.needs.NeedGoal;

/** Brings a blocked order back later, because the world may have changed by then. */
public final class RetryPolicy {
    private static final String BLOCKED_AT = "blockedAt";
    private static final String RETRIES = "retries";
    public static final String MISSING_ITEM = "blockedMissingItem";

    private RetryPolicy() {
    }

    public static void markBlocked(AgentGoal goal, long gameTime) {
        goal.putMetadata(BLOCKED_AT, gameTime);
    }

    /** The wait doubles with every retry. */
    public static boolean isDue(AgentGoal goal, long gameTime, int firstWait, int maximumRetries) {
        int retries = NeedGoal.counter(goal, RETRIES, 0);
        return isRetryable(goal, maximumRetries)
            && gameTime - blockedAt(goal) >= (long) firstWait << retries;
    }

    public static boolean isRetryable(AgentGoal goal, int maximumRetries) {
        return goal.getOrigin() == GoalOrigin.USER && goal.getStatus() == GoalStatus.BLOCKED
            && blockedAt(goal) >= 0 && NeedGoal.counter(goal, RETRIES, 0) < maximumRetries;
    }

    /** The same order as a new goal: the old one has spent its budget. */
    public static AgentGoal renew(AgentGoal goal, long now) {
        GoalBudget spent = goal.getBudget();
        AgentGoal next = AgentGoal.create(goal.getDescription(), goal.getOrigin(), goal.getPriority(), null, now,
            GoalBudget.fromConfiguredLimits(spent.getMaxRetriesPerStep(), spent.getMaxReplans(),
                spent.getMaxLlmCalls(), spent.getMaxConsecutiveFailures(), spent.getMaxRepeatedFailureFingerprint()));
        next.setConstraints(goal.getConstraints());
        Object controller = goal.getMetadata().get("controllerUuid");
        if (controller != null) next.putMetadata("controllerUuid", controller);
        next.putMetadata(RETRIES, NeedGoal.counter(goal, RETRIES, 0) + 1);
        return next;
    }

    private static long blockedAt(AgentGoal goal) {
        try {
            return Long.parseLong(String.valueOf(goal.getMetadata().get(BLOCKED_AT)));
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }
}
