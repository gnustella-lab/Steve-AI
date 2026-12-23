package com.steve.ai.autonomy.needs;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;

/**
 * Tells whether Steve can walk away from here over the ground. Caves do not count, however wide they are. His own stairs and tunnels are one block wide, so a few
 * places with room on all four sides mean that he is out of them. A ledge on a cliff has such places too,
 * but there he soon runs out of ground.
 */
final class OpenGround {
    private static final int WIDE_PLACES = 3;
    private static final int MIN_PLACES = 100;
    private static final int MAX_PLACES = 400;
    private static final int MAX_DROP = 3;
    /** So far below the top of its column a place still belongs to the surface: under a tree, in a ditch. */
    static final int DEPTH = 3;

    private OpenGround() {
    }

    static boolean isReachable(ServerLevel level, BlockPos feet, boolean onGround) {
        if (!isFree(level, feet)) return true;
        BlockPos start = landing(level, feet);
        // In the air he is on his way somewhere, but on the edge of a leaf he stands above nothing for good.
        if (start == null) return !onGround;
        Deque<BlockPos> open = new ArrayDeque<>();
        Set<BlockPos> seen = new HashSet<>();
        open.add(start.immutable());
        seen.add(start.immutable());
        int widePlaces = 0;
        while (!open.isEmpty() && seen.size() < MAX_PLACES) {
            BlockPos place = open.poll();
            int ways = 0;
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                BlockPos next = step(level, place, direction);
                if (next == null) continue;
                ways++;
                if (seen.add(next)) open.add(next);
            }
            if (ways == 4) widePlaces++;
            if (widePlaces >= WIDE_PLACES && seen.size() >= MIN_PLACES) return true;
        }
        return false;
    }

    /** Where a step in this direction ends, or null when it is blocked. */
    private static BlockPos step(ServerLevel level, BlockPos from, Direction direction) {
        BlockPos next = from.relative(direction);
        if (!level.isLoaded(next) || isDeep(level, next)) return null;
        if (!isFree(level, next)) {
            return isFree(level, from.above()) && isFree(level, next.above()) ? next.above() : null;
        }
        return landing(level, next);
    }

    private static BlockPos landing(ServerLevel level, BlockPos feet) {
        for (int drop = 0; drop <= MAX_DROP; drop++) {
            if (hasFooting(level, feet.below(drop))) return feet.below(drop);
        }
        return null;
    }

    static boolean isDeep(ServerLevel level, BlockPos feet) {
        return level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, feet.getX(), feet.getZ()) > feet.getY() + DEPTH;
    }

    private static boolean isFree(ServerLevel level, BlockPos feet) {
        return isPassable(level, feet) && isPassable(level, feet.above());
    }

    /** Solid ground, or water to swim in. */
    private static boolean hasFooting(ServerLevel level, BlockPos feet) {
        return !isPassable(level, feet.below()) || !level.getFluidState(feet).isEmpty()
            || !level.getFluidState(feet.below()).isEmpty();
    }

    private static boolean isPassable(ServerLevel level, BlockPos position) {
        return level.getBlockState(position).getCollisionShape(level, position).isEmpty();
    }
}
