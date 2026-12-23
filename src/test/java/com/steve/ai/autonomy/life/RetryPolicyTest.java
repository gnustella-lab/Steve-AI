package com.steve.ai.autonomy.life;

import com.steve.ai.autonomy.AgentGoal;
import com.steve.ai.autonomy.GoalConstraints;
import com.steve.ai.autonomy.GoalOrigin;
import com.steve.ai.autonomy.GoalPriority;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RetryPolicyTest {
    private static AgentGoal blocked(GoalOrigin origin, long now) {
        AgentGoal goal = AgentGoal.create("Get me 3 bread", origin, GoalPriority.USER, null, 0);
        goal.activate(0);
        goal.block("no wheat", 0);
        RetryPolicy.markBlocked(goal, now);
        return goal;
    }

    @Test
    void waitsLongerEachTimeAndGivesUpAfterThreeRetries() {
        AgentGoal goal = blocked(GoalOrigin.USER, 1_000);
        long[] waits = {2_400, 4_800, 9_600};
        long now = 1_000;
        for (long wait : waits) {
            assertFalse(RetryPolicy.isDue(goal, now + wait - 1, 2_400, 3));
            assertTrue(RetryPolicy.isDue(goal, now + wait, 2_400, 3));
            now += wait;
            goal = RetryPolicy.renew(goal, now);
            goal.activate(now);
            goal.block("still no wheat", now);
            RetryPolicy.markBlocked(goal, now);
        }
        assertFalse(RetryPolicy.isDue(goal, now + 1_000_000, 2_400, 3));
    }

    @Test
    void theNewAttemptKeepsTheOrderButNotTheSpentBudget() {
        AgentGoal goal = blocked(GoalOrigin.USER, 0);
        goal.getBudget().recordLlmCall();
        goal.setConstraints(GoalConstraints.forItem("minecraft:bread", 3));
        goal.putMetadata("controllerUuid", "00000000-0000-0000-0000-000000000001");
        AgentGoal next = RetryPolicy.renew(goal, 5);
        assertEquals("Get me 3 bread", next.getDescription());
        assertEquals(3, next.getConstraints().targetQuantity());
        assertEquals("00000000-0000-0000-0000-000000000001", next.getMetadata().get("controllerUuid"));
        assertEquals(0, next.getBudget().getLlmCalls());
    }

    @Test
    void onlyOrdersFromPeopleComeBack() {
        assertFalse(RetryPolicy.isDue(blocked(GoalOrigin.PREREQUISITE, 0), 1_000_000, 2_400, 3));
        assertFalse(RetryPolicy.isDue(blocked(GoalOrigin.AUTONOMOUS, 0), 1_000_000, 2_400, 3));
    }
}
