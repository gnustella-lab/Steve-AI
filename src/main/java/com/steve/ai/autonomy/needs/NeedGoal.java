package com.steve.ai.autonomy.needs;

import com.steve.ai.autonomy.AgentGoal;
import com.steve.ai.autonomy.GoalBudget;
import com.steve.ai.autonomy.GoalOrigin;
import com.steve.ai.autonomy.GoalPriority;

/** A self-created goal whose success condition is "this bar reached its target". */
public final class NeedGoal {
    private static final String NEED = "need";
    private static final String TARGET = "needTarget";

    private NeedGoal() {
    }

    public static AgentGoal create(Need need, int target, long now, GoalBudget budget) {
        AgentGoal goal = AgentGoal.create(need.goalDescription(), GoalOrigin.AUTONOMOUS,
            GoalPriority.AUTONOMOUS, null, now, budget);
        goal.putMetadata(NEED, need.name());
        goal.putMetadata(TARGET, target);
        return goal;
    }

    /** Returns null unless Steve created this goal to satisfy a need. */
    public static Need needOf(AgentGoal goal) {
        if (goal == null || goal.getOrigin() != GoalOrigin.AUTONOMOUS) return null;
        return Need.tryParse(goal.getMetadata().get(NEED));
    }

    public static int targetOf(AgentGoal goal) {
        return counter(goal, TARGET, 100);
    }

    /** Increments a small persisted counter and returns the new value. */
    public static int increment(AgentGoal goal, String key) {
        int next = counter(goal, key, 0) + 1;
        goal.putMetadata(key, next);
        return next;
    }

    public static int counter(AgentGoal goal, String key, int fallback) {
        try {
            return Integer.parseInt(String.valueOf(goal.getMetadata().get(key)));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
