package com.steve.ai.autonomy.needs;

import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NeedScoresTest {
    private static final int LOW = 40;

    /** A healthy, fed, equipped Steve in daylight with room to spare. */
    private static NeedReadings content() {
        return new NeedReadings(20, 20, 40, false, false, 1.0, 1.0, 0.0, 20, 27, 0);
    }

    @Test
    void contentSteveHasNoUrgentNeed() {
        assertEquals(Optional.empty(), NeedScores.of(content()).mostUrgent(LOW, Set.of()));
    }

    @Test
    void healthIsAPercentageOfMaximum() {
        var readings = new NeedReadings(5, 20, 40, false, false, 1, 1, 0, 20, 27, 0);
        assertEquals(25, NeedScores.of(readings).get(Need.HEALTH));
    }

    @Test
    void carriedNutritionFillsTheFoodBarAndIsCapped() {
        assertEquals(50, NeedScores.of(new NeedReadings(20, 20, 20, false, false, 1, 1, 0, 20, 27, 0))
            .get(Need.FOOD));
        assertEquals(100, NeedScores.of(new NeedReadings(20, 20, 400, false, false, 1, 1, 0, 20, 27, 0))
            .get(Need.FOOD));
    }

    @Test
    void shelterOnlyMattersAtNightInTheOpen() {
        var dayOpen = new NeedReadings(20, 20, 40, false, false, 1, 1, 0, 20, 27, 0);
        var nightOpen = new NeedReadings(20, 20, 40, true, false, 1, 1, 0, 20, 27, 0);
        var nightCovered = new NeedReadings(20, 20, 40, true, true, 1, 1, 0, 20, 27, 0);
        assertEquals(100, NeedScores.of(dayOpen).get(Need.SHELTER));
        assertEquals(0, NeedScores.of(nightOpen).get(Need.SHELTER));
        assertEquals(100, NeedScores.of(nightCovered).get(Need.SHELTER));
    }

    @Test
    void missingPickaxeIsUrgentEvenWithSwordAndFullArmor() {
        var readings = new NeedReadings(20, 20, 40, false, false, 0, 1, 1, 20, 27, 0);
        assertEquals(Optional.of(Need.KIT), NeedScores.of(readings).mostUrgent(LOW, Set.of()));
    }

    @Test
    void freshPickaxeAndSwordSatisfyTheKitWithoutArmor() {
        assertTrue(NeedScores.of(content()).get(Need.KIT) >= 70);
    }

    @Test
    void fullInventoryIsNoProblemWhenNothingCanBePutAway() {
        var keepsakes = new NeedReadings(20, 20, 40, false, false, 1, 1, 0, 0, 27, 0);
        var junk = new NeedReadings(20, 20, 40, false, false, 1, 1, 0, 0, 27, 15);
        assertEquals(100, NeedScores.of(keepsakes).get(Need.SPACE));
        assertEquals(0, NeedScores.of(junk).get(Need.SPACE));
    }

    @Test
    void lowestBarWinsAndTiesFollowSurvivalOrder() {
        var hurtAndHungry = new NeedReadings(2, 20, 0, true, false, 0, 0, 0, 27, 27, 0);
        assertEquals(Optional.of(Need.FOOD), NeedScores.of(hurtAndHungry).mostUrgent(LOW, Set.of()));
    }

    @Test
    void needsOnCooldownAreSkipped() {
        var hungryUnarmed = new NeedReadings(20, 20, 0, false, false, 0, 0, 0, 27, 27, 0);
        assertEquals(Optional.of(Need.KIT),
            NeedScores.of(hungryUnarmed).mostUrgent(LOW, Set.of(Need.FOOD)));
    }

    @Test
    void nightInTheOpenInterruptsLessUrgentWork() {
        var nightWithoutTools = new NeedReadings(20, 20, 40, true, false, 0, 0, 0, 27, 27, 0);
        assertEquals(Optional.of(Need.SHELTER),
            NeedScores.of(nightWithoutTools).preempting(Need.KIT, LOW, Set.of()));
    }

    @Test
    void ordinaryNeedsNeverInterruptEachOther() {
        var hungryWithWornTools = new NeedReadings(20, 20, 0, false, false, 0.3, 0, 0, 27, 27, 0);
        assertEquals(Optional.empty(),
            NeedScores.of(hungryWithWornTools).preempting(Need.KIT, LOW, Set.of()));
    }

    @Test
    void aNeedNeverInterruptsItselfOrALowerBar() {
        var hurtAtNight = new NeedReadings(6, 20, 40, true, false, 1, 1, 0, 27, 27, 0);
        var scores = NeedScores.of(hurtAtNight);
        assertEquals(Optional.empty(), scores.preempting(Need.SHELTER, LOW, Set.of()));
        assertEquals(Optional.of(Need.SHELTER), scores.preempting(Need.HEALTH, LOW, Set.of()));
    }
}
