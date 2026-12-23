package com.steve.ai.autonomy.needs;

import com.steve.ai.action.Task;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Turns one need into the next short horizon of registered actions.
 *
 * <p>The planner is stateless: Steve looks again after every horizon, so each call only has to
 * answer "what is the next useful step from here?". An empty list means no safe step is known.</p>
 */
public final class NeedPlanner {
    /** A replacement is made while the old tool still works, so the kit can reach the high mark. */
    private static final double WORN = 0.9;
    private static final int CHEST_PLANKS = 8;
    private static final int FURNACE_COBBLESTONE = 8;
    private static final int MAX_DEPOSIT = 256;
    private static final int MAX_DEPOSIT_KINDS = 8;
    private static final int MAX_SMELT = 16;
    private static final int REACH = 3;
    private static final int MAX_WALK = 32;

    /** Blocks a shelter may use, cheapest first. */
    public static final List<String> SHELTER_BLOCKS = List.of("minecraft:dirt", "minecraft:cobblestone",
        "minecraft:cobbled_deepslate", "minecraft:stone", "minecraft:netherrack");
    private static final Map<String, String> COOKED = new TreeMap<>(Map.of(
        "minecraft:beef", "minecraft:cooked_beef",
        "minecraft:porkchop", "minecraft:cooked_porkchop",
        "minecraft:mutton", "minecraft:cooked_mutton",
        "minecraft:chicken", "minecraft:cooked_chicken",
        "minecraft:rabbit", "minecraft:cooked_rabbit",
        "minecraft:cod", "minecraft:cooked_cod",
        "minecraft:salmon", "minecraft:cooked_salmon",
        "minecraft:potato", "minecraft:baked_potato"));

    public List<Task> next(Need need, NeedWorld world) {
        return switch (need) {
            case HEALTH -> world.bestFood() == null ? food(world)
                : List.of(new Task("consume_item", Map.of("item", world.bestFood())));
            case FOOD -> food(world);
            case SHELTER -> shelter(world);
            case KIT -> kit(world);
            case SPACE -> space(world);
        };
    }

    private List<Task> food(NeedWorld world) {
        if (world.foodDrop() != null) {
            return List.of(WorkSteps.quantified("pickup_item", "item", world.foodDrop(), world.foodDropCount()));
        }
        if (WorkSteps.hasCoal(world)) {
            for (Map.Entry<String, String> dish : COOKED.entrySet()) {
                int raw = world.count(dish.getKey());
                if (raw == 0) continue;
                if (world.furnaceNearby() || world.count("minecraft:furnace") > 0) {
                    return List.of(WorkSteps.quantified("smelt", "item", dish.getValue(), Math.min(raw, MAX_SMELT)));
                }
                if (world.count("minecraft:cobblestone") >= FURNACE_COBBLESTONE
                        && world.count("minecraft:crafting_table") > 0) {
                    return List.of(WorkSteps.quantified("craft", "item", "minecraft:furnace", 1));
                }
            }
        }
        if (world.huntable() != null) {
            return List.of(new Task("attack", Map.of("target", world.huntable())));
        }
        return WorkSteps.explore(world);
    }

    private List<Task> shelter(NeedWorld world) {
        if (world.hop() != null) return List.of(WorkSteps.walkTo(world.hop()));
        int available = SHELTER_BLOCKS.stream().mapToInt(world::count).sum();
        if (available >= world.missingWalls()) return List.of(new Task("shelter", Map.of()));
        if (world.nearestFill() == null) return List.of();
        return List.of(WorkSteps.quantified("gather", "resource", world.nearestFill(),
            world.missingWalls() - available));
    }

    private List<Task> kit(NeedWorld world) {
        if (world.pickaxe() < WORN) return WorkSteps.craftTool(world, "pickaxe", 3, 2);
        if (world.weapon() < WORN) return WorkSteps.craftTool(world, "sword", 2, 1);
        return List.of();
    }

    private List<Task> space(NeedWorld world) {
        if (world.excess().isEmpty()) return List.of();
        // Everything ends up at home, where Steve finds it again.
        if (world.hop() != null) {
            return world.underground() ? WorkSteps.explore(world) : List.of(WorkSteps.walkTo(world.hop()));
        }
        if (world.chest() != null) {
            // No first part of the way was found; the chest itself is beyond the loaded land.
            if (!world.position().closerThan(world.chest(), MAX_WALK)) return WorkSteps.explore(world);
            List<Task> tasks = new ArrayList<>();
            if (!world.position().closerThan(world.chest(), REACH)) tasks.add(WorkSteps.walkTo(world.chest()));
            new TreeMap<>(world.excess()).entrySet().stream().limit(MAX_DEPOSIT_KINDS)
                .forEach(entry -> tasks.add(WorkSteps.quantified("deposit_item", "item", entry.getKey(),
                    Math.min(entry.getValue(), MAX_DEPOSIT))));
            return List.copyOf(tasks);
        }
        if (world.chestSpot() == null) return WorkSteps.explore(world);
        if (world.count("minecraft:chest") > 0) {
            BlockPos spot = world.chestSpot();
            return List.of(new Task("place", Map.of("block", "minecraft:chest",
                "x", spot.getX(), "y", spot.getY(), "z", spot.getZ())));
        }
        return WorkSteps.withPlanks(world, CHEST_PLANKS + WorkSteps.tablePlanks(world),
            WorkSteps.quantified("craft", "item", "minecraft:chest", 1));
    }
}
