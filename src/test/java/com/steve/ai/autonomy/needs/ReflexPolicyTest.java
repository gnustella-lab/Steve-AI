package com.steve.ai.autonomy.needs;

import com.steve.ai.autonomy.needs.ReflexPolicy.Reflex;
import com.steve.ai.autonomy.needs.ReflexPolicy.Situation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ReflexPolicyTest {
    private static final double NONE_NEAR = Double.POSITIVE_INFINITY;
    private final ReflexPolicy policy = new ReflexPolicy(6, 14);

    @Test
    void calmHealthySteveDoesNothing() {
        assertEquals(Reflex.NONE, policy.decide(new Situation(20, true, NONE_NEAR, false, false, false, false)));
    }

    @Test
    void healthySteveFightsACloseThreat() {
        assertEquals(Reflex.FIGHT, policy.decide(new Situation(20, false, 6, false, false, false, false)));
    }

    @Test
    void weakSteveFlees() {
        assertEquals(Reflex.FLEE, policy.decide(new Situation(6, true, 11, false, false, false, false)));
    }

    @Test
    void explosiveThreatIsNeverFoughtHandToHand() {
        assertEquals(Reflex.FLEE, policy.decide(new Situation(20, false, 6, true, false, false, false)));
    }

    @Test
    void woundedSteveEatsOnlyWhenNothingIsClose() {
        assertEquals(Reflex.EAT, policy.decide(new Situation(14, true, NONE_NEAR, false, false, false, false)));
        assertEquals(Reflex.FIGHT, policy.decide(new Situation(14, true, 7, false, false, false, false)));
        assertEquals(Reflex.NONE, policy.decide(new Situation(14, false, NONE_NEAR, false, false, false, false)));
    }

    @Test
    void shelteredSteveStaysInsideAndMayEat() {
        assertEquals(Reflex.NONE, policy.decide(new Situation(20, true, 2, false, true, false, false)));
        assertEquals(Reflex.EAT, policy.decide(new Situation(5, true, 2, false, true, false, false)));
    }

    @Test
    void aFightOrderedByThePlayerIsNotInterruptedByAnotherFight() {
        assertEquals(Reflex.NONE, policy.decide(new Situation(20, false, 4, false, false, true, false)));
        assertEquals(Reflex.FLEE, policy.decide(new Situation(5, false, 4, false, false, true, false)));
    }

    @Test
    void corneredSteveFightsInsteadOfWaitingForTheEnd() {
        assertEquals(Reflex.FIGHT, policy.decide(new Situation(3, false, 2, false, false, false, true)));
        assertEquals(Reflex.FLEE, policy.decide(new Situation(3, false, 2, true, false, false, true)));
    }
}
