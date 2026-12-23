package com.steve.ai.security;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;

/**
 * Tells what belongs to nature from what probably belongs to someone.
 *
 * <p>A Steve that acts on his own initiative may only take the former. The checks are conservative:
 * when in doubt, the block or animal is left alone.</p>
 */
public final class WildResources {
    private static final int BUILD_MARGIN = 4;
    private static final int MAX_TREE_LOGS = 128;
    private static final Set<Block> GROUND = Set.of(Blocks.DIRT, Blocks.GRASS_BLOCK, Blocks.COARSE_DIRT,
        Blocks.PODZOL, Blocks.SAND, Blocks.RED_SAND, Blocks.GRAVEL, Blocks.CLAY, Blocks.STONE,
        Blocks.DEEPSLATE, Blocks.GRANITE, Blocks.DIORITE, Blocks.ANDESITE, Blocks.TUFF, Blocks.NETHERRACK,
        Blocks.CALCITE, Blocks.SMOOTH_BASALT, Blocks.DRIPSTONE_BLOCK, Blocks.MUD, Blocks.ROOTED_DIRT,
        Blocks.MOSS_BLOCK, Blocks.MYCELIUM);

    private static final Set<Block> OBSTACLES = Set.of(Blocks.SANDSTONE, Blocks.RED_SANDSTONE,
        Blocks.MANGROVE_ROOTS, Blocks.MUDDY_MANGROVE_ROOTS, Blocks.SNOW_BLOCK, Blocks.POWDER_SNOW,
        Blocks.MAGMA_BLOCK, Blocks.BASALT, Blocks.BLACKSTONE, Blocks.SOUL_SAND, Blocks.SOUL_SOIL,
        Blocks.POINTED_DRIPSTONE, Blocks.AMETHYST_BLOCK, Blocks.AMETHYST_CLUSTER, Blocks.LARGE_AMETHYST_BUD,
        Blocks.MEDIUM_AMETHYST_BUD, Blocks.SMALL_AMETHYST_BUD, Blocks.BROWN_MUSHROOM_BLOCK,
        Blocks.RED_MUSHROOM_BLOCK, Blocks.MUSHROOM_STEM, Blocks.CACTUS, Blocks.BAMBOO, Blocks.SCULK);

    private static final Set<EntityType<?>> GAME = Set.of(EntityTypes.COW, EntityTypes.PIG,
        EntityTypes.SHEEP, EntityTypes.CHICKEN, EntityTypes.RABBIT);

    private WildResources() {
    }

    /** @param own blocks that the asking Steve put down himself; they do not make a place somebody's build */
    public static boolean isWild(ServerLevel level, BlockPos position, Set<BlockPos> own) {
        BlockState state = level.getBlockState(position);
        if (state.is(BlockTags.LOGS)) return belongsToTree(level, position);
        return (GROUND.contains(state.getBlock()) || isOre(state)) && !isNearBuild(level, position, own);
    }

    /** Sand, earth, rock and the like, wherever it is: for the moment when it is about to suffocate him. */
    public static boolean isNaturalGround(BlockState state) {
        return GROUND.contains(state.getBlock()) || OBSTACLES.contains(state.getBlock())
            || state.is(BlockTags.TERRACOTTA) || state.is(BlockTags.LEAVES) || state.is(BlockTags.ICE);
    }

    /** More kinds of natural blocks, which Steve leaves alone unless they stand between him and the way out. */
    public static boolean isNaturalObstacle(ServerLevel level, BlockPos position, Set<BlockPos> own) {
        if (isWild(level, position, own)) return true;
        BlockState state = level.getBlockState(position);
        boolean natural = state.is(BlockTags.TERRACOTTA) || state.is(BlockTags.LEAVES) || state.is(BlockTags.ICE)
            || OBSTACLES.contains(state.getBlock());
        return natural && !isNearBuild(level, position, own);
    }

    /** Adult food animals that nobody named, leashed or fenced in. */
    public static boolean isGame(ServerLevel level, Entity entity) {
        return entity instanceof Animal animal && GAME.contains(animal.getType())
            && animal.isAlive() && !animal.isBaby()
            && !animal.hasCustomName() && !animal.isLeashed() && !animal.isVehicle()
            && !isNearBuild(level, animal.blockPosition(), Set.of());
    }

    private static boolean isOre(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().endsWith("_ore");
    }

    /** Follows connected logs until one touches leaves that grew there; placed leaves do not count. */
    private static boolean belongsToTree(ServerLevel level, BlockPos start) {
        Deque<BlockPos> open = new ArrayDeque<>();
        Set<BlockPos> seen = new HashSet<>();
        open.add(start.immutable());
        seen.add(start.immutable());
        while (!open.isEmpty() && seen.size() <= MAX_TREE_LOGS) {
            BlockPos log = open.poll();
            for (Direction direction : Direction.values()) {
                BlockPos neighbor = log.relative(direction);
                if (!level.isLoaded(neighbor)) continue;
                BlockState state = level.getBlockState(neighbor);
                if (state.getBlock() instanceof LeavesBlock && !state.getValue(LeavesBlock.PERSISTENT)) return true;
            }
            for (BlockPos neighbor : BlockPos.betweenClosed(log.offset(-1, -1, -1), log.offset(1, 1, 1))) {
                if (level.isLoaded(neighbor) && level.getBlockState(neighbor).is(BlockTags.LOGS)
                        && !seen.contains(neighbor)) {
                    BlockPos next = neighbor.immutable();
                    seen.add(next);
                    open.add(next);
                }
            }
        }
        return false;
    }

    private static boolean isNearBuild(ServerLevel level, BlockPos center, Set<BlockPos> own) {
        for (BlockPos position : BlockPos.betweenClosed(
                center.offset(-BUILD_MARGIN, -BUILD_MARGIN, -BUILD_MARGIN),
                center.offset(BUILD_MARGIN, BUILD_MARGIN, BUILD_MARGIN))) {
            if (level.isLoaded(position) && looksBuilt(level.getBlockState(position)) && !own.contains(position)) return true;
        }
        return false;
    }

    private static boolean looksBuilt(BlockState state) {
        if (state.isAir()) return false;
        return state.hasBlockEntity()
            || state.is(BlockTags.PLANKS) || state.is(BlockTags.STAIRS) || state.is(BlockTags.SLABS)
            || state.is(BlockTags.FENCES) || state.is(BlockTags.FENCE_GATES) || state.is(BlockTags.WALLS)
            || state.is(BlockTags.DOORS) || state.is(BlockTags.TRAPDOORS) || state.is(BlockTags.BEDS)
            || state.is(BlockTags.WOOL) || state.is(BlockTags.RAILS)
            || state.is(Blocks.TORCH) || state.is(Blocks.WALL_TORCH) || state.is(Blocks.LADDER)
            || state.is(Blocks.CRAFTING_TABLE) || state.is(Blocks.FARMLAND) || state.is(Blocks.GLASS)
            || state.is(Blocks.COBBLESTONE) || state.is(Blocks.STONE_BRICKS) || state.is(Blocks.BRICKS);
    }
}
