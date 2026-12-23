package com.steve.ai.autonomy.needs;

import net.minecraft.core.BlockPos;

/**
 * Learns from failed walks that there is no way out of here, whatever the place looks like. The blocks
 * alone cannot always tell, for example between thorns or in the mud under mangroves.
 */
public final class StuckSense {
    private static final int FAILURES = 5;
    private static final int RANGE = 5;

    private BlockPos place;
    private int failures;

    public void walkFailed(BlockPos position) {
        forgetWhenFarFrom(position);
        if (place == null) place = position.immutable();
        failures++;
    }

    /** He looked in every direction and there is land, but no path to any of it. */
    public void noWayOut(BlockPos position) {
        walkFailed(position);
        failures = FAILURES;
    }

    public boolean isStuck(BlockPos position) {
        forgetWhenFarFrom(position);
        return failures >= FAILURES;
    }

    private void forgetWhenFarFrom(BlockPos position) {
        if (place != null && !place.closerThan(position, RANGE)) {
            place = null;
            failures = 0;
        }
    }
}
