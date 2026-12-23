package com.steve.ai.autonomy.needs;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StuckSenseTest {
    private static final BlockPos HERE = new BlockPos(100, 61, -100);
    private final StuckSense sense = new StuckSense();

    @Test
    void severalFailedWalksInOnePlaceMeanStuck() {
        for (int i = 0; i < 4; i++) sense.walkFailed(HERE.east(i % 2));
        assertFalse(sense.isStuck(HERE));
        sense.walkFailed(HERE);
        assertTrue(sense.isStuck(HERE));
        assertTrue(sense.isStuck(HERE.north(3)), "A few steps do not make him free");
    }

    @Test
    void failuresInDifferentPlacesDoNotAddUp() {
        for (int i = 0; i < 20; i++) sense.walkFailed(HERE.east(i * 6));
        assertFalse(sense.isStuck(HERE.east(19 * 6)));
    }

    @Test
    void whoGotAwayIsFreeEvenWhenHeComesBack() {
        for (int i = 0; i < 5; i++) sense.walkFailed(HERE);
        assertFalse(sense.isStuck(HERE.east(6)));
        assertFalse(sense.isStuck(HERE));
    }

    @Test
    void seeingNoWayInAnyDirectionIsEnough() {
        sense.noWayOut(HERE);
        assertTrue(sense.isStuck(HERE));
        assertFalse(sense.isStuck(HERE.east(6)));
    }
}
