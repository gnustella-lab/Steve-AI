package com.steve.ai.autonomy.needs;

import com.steve.ai.entity.SteveEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;

/** The one-block room Steve closes around himself for the night and takes down again. */
public final class Shelter {
    private static final double REACH = 5.0;

    private Shelter() {
    }

    /** Positions around a standing Steve that are still open: feet, head, then roof. */
    public static List<BlockPos> missingWalls(ServerLevel level, BlockPos feet) {
        List<BlockPos> walls = new ArrayList<>();
        walls.add(feet.below());
        for (BlockPos center : List.of(feet, feet.above())) {
            for (Direction direction : Direction.Plane.HORIZONTAL) walls.add(center.relative(direction));
        }
        walls.add(feet.above(2));
        walls.removeIf(position -> !level.getBlockState(position).canBeReplaced());
        return walls;
    }

    /** Walls around somebody in water, or next to it, would keep the water in. */
    public static boolean isDry(ServerLevel level, BlockPos feet) {
        for (BlockPos center : List.of(feet, feet.above())) {
            if (!level.getFluidState(center).isEmpty()) return false;
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                if (!level.getFluidState(center.relative(direction)).isEmpty()) return false;
            }
        }
        // Afloat he bobs up into the air above the water.
        return level.getFluidState(feet.below()).isEmpty() && level.getFluidState(feet.above(2)).isEmpty();
    }

    /** True while Steve stands inside walls that he built. */
    public static boolean isInside(SteveEntity steve) {
        return steve.getMemory().getNeeds().hasShelter()
            && steve.level() instanceof ServerLevel level
            && missingWalls(level, steve.feetPosition()).isEmpty();
    }

    /** First carried building block, cheapest kind first, or null. */
    public static Block carriedBlock(SteveEntity steve) {
        for (String id : NeedPlanner.SHELTER_BLOCKS) {
            Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(id));
            if (steve.getSteveInventory().count(item) > 0) return Block.byItem(item);
        }
        return null;
    }

    /** Takes the walls down and keeps the blocks. Walls that are out of reach are left behind. */
    public static void open(SteveEntity steve) {
        NeedsMemory memory = steve.getMemory().getNeeds();
        if (steve.level() instanceof ServerLevel level) {
            for (BlockPos position : memory.getShelter()) {
                if (!level.isLoaded(position) || !steve.blockPosition().closerThan(position, REACH)) continue;
                Item item = placedItem(level.getBlockState(position).getBlock());
                if (item == null || !level.destroyBlock(position, false, steve)) continue;
                ItemStack wall = new ItemStack(item);
                ItemStack leftover = steve.isAlive() ? steve.getSteveInventory().insert(wall) : wall;
                if (!leftover.isEmpty()) Block.popResource(level, position, leftover);
            }
        }
        memory.clearShelter();
    }

    /** The item that was used for a wall, or null when somebody replaced the wall. */
    private static Item placedItem(Block block) {
        if (block == Blocks.GRASS_BLOCK) return Items.DIRT; // grass may spread onto dirt overnight
        String id = BuiltInRegistries.BLOCK.getKey(block).toString();
        return NeedPlanner.SHELTER_BLOCKS.contains(id) ? block.asItem() : null;
    }
}
