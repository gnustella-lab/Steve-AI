package com.steve.ai.autonomy.needs;

import com.steve.ai.autonomy.AgentGoal;
import com.steve.ai.autonomy.GoalBudget;
import com.steve.ai.autonomy.GoalEvaluator;
import com.steve.ai.autonomy.GoalOrigin;
import com.steve.ai.autonomy.GoalPriority;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class NeedGoalTest {
    private static NeedScores withFood(int nutrition) {
        return NeedScores.of(new NeedReadings(20, 20, nutrition, false, false, 1, 1, 0, 20, 27, 0));
    }

    @Test
    void goalRemembersItsNeedAcrossASave() {
        AgentGoal goal = NeedGoal.create(Need.FOOD, 70, 5, new GoalBudget());
        assertEquals(GoalOrigin.AUTONOMOUS, goal.getOrigin());
        assertEquals(Need.FOOD, NeedGoal.needOf(AgentGoal.load(goal.save())));
    }

    @Test
    void userGoalsHaveNoNeed() {
        AgentGoal goal = AgentGoal.create("Stock up on food", GoalOrigin.USER, GoalPriority.USER, null, 0);
        goal.putMetadata("need", "FOOD");
        assertNull(NeedGoal.needOf(goal), "Only self-created goals can carry a need");
        assertNull(NeedGoal.needOf(null));
    }

    @Test
    void goalIsVerifiedByItsBar() {
        AgentGoal goal = NeedGoal.create(Need.FOOD, 70, 0, new GoalBudget());
        assertEquals(GoalEvaluator.Status.IN_PROGRESS,
            GoalEvaluator.evaluateNeed(goal, withFood(27)).status());
        var done = GoalEvaluator.evaluateNeed(goal, withFood(28));
        assertEquals(GoalEvaluator.Status.COMPLETE, done.status());
        assertEquals(true, done.deterministic());
    }
}
