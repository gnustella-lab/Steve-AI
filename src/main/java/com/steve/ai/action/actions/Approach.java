package com.steve.ai.action.actions;

import com.steve.ai.entity.SteveEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Walks Steve towards a block and tells when it can be worked on.
 *
 * <p>Steve prefers to stand right next to the block. When he stops getting closer, arm's length is
 * enough; beyond that the block counts as unreachable instead of blocking the action for minutes.</p>
 */
public final class Approach {
    enum Status { WALKING, ARRIVED, UNREACHABLE }

    private static final double NEXT_TO = 2.0;
    private static final double ARMS_LENGTH = 4.5;
    private static final int SETTLE_TICKS = 20;
    private static final int GIVE_UP_TICKS = 200;

    private final SteveEntity steve;
    private final BlockPos target;
    /** Where to walk: below a branch rather than up to it, where no path can lead. */
    private final BlockPos footing;
    private double closest = Double.POSITIVE_INFINITY;
    private int ticksWithoutProgress;

    Approach(SteveEntity steve, BlockPos target) {
        this.steve = steve;
        this.target = target;
        this.footing = footingBelow(steve.level(), target);
    }

    Status tick() {
        double distance = Math.sqrt(steve.blockPosition().distSqr(target));
        if (distance < NEXT_TO) return Status.ARRIVED;
        if (distance < closest) {
            closest = distance;
            ticksWithoutProgress = 0;
        } else {
            ticksWithoutProgress++;
        }
        if (ticksWithoutProgress >= SETTLE_TICKS && distance <= ARMS_LENGTH) return Status.ARRIVED;
        if (ticksWithoutProgress >= GIVE_UP_TICKS) return Status.UNREACHABLE;
        steve.getNavigation().moveTo(footing.getX() + 0.5, footing.getY(), footing.getZ() + 0.5, 1.0);
        return Status.WALKING;
    }

    /** False for a log so high up in a tree that nobody standing below gets hold of it. */
    public static boolean isWithinReach(Level level, BlockPos target) {
        return !level.getBlockState(target).is(BlockTags.LOGS) || !footingBelow(level, target).equals(target)
            || !level.getBlockState(target.below()).getCollisionShape(level, target.below()).isEmpty()
                && !level.getBlockState(target.below()).is(BlockTags.LOGS);
    }

    private static BlockPos footingBelow(Level level, BlockPos target) {
        BlockPos footing = target;
        while (target.getY() - footing.getY() < ARMS_LENGTH - 1) {
            BlockState below = level.getBlockState(footing.below());
            if (!below.is(BlockTags.LOGS) && !below.is(BlockTags.LEAVES)
                    && !below.getCollisionShape(level, footing.below()).isEmpty()) return footing;
            footing = footing.below();
        }
        return target;
    }
}
