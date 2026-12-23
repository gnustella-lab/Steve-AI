package com.steve.ai.autonomy.ladder;

import com.steve.ai.action.Task;
import com.steve.ai.autonomy.needs.NeedWorld;
import com.steve.ai.autonomy.needs.WorkSteps;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Plans the next step towards one item of the main progression, from the first table to diamonds.
 *
 * <p>Pure and short-sighted like the need planner: after every step it is asked again. Items it does
 * not know are refused, never guessed.</p>
 */
public final class ItemPlanner {
    private static final String TABLE = "minecraft:crafting_table";
    private static final String COBBLESTONE = "minecraft:cobblestone";
    private static final String STICK = "minecraft:stick";
    private static final String FURNACE = "minecraft:furnace";
    private static final String IRON_PICKAXE = "minecraft:iron_pickaxe";

    /** Known items, easiest first. */
    private static final List<String> KNOWN = List.of(TABLE, COBBLESTONE, "minecraft:stone_pickaxe",
        "minecraft:iron_ingot", IRON_PICKAXE, "minecraft:iron_boots", "minecraft:iron_helmet",
        "minecraft:iron_leggings", "minecraft:iron_chestplate", "minecraft:diamond",
        "minecraft:diamond_boots", "minecraft:diamond_helmet", "minecraft:diamond_leggings",
        "minecraft:diamond_chestplate");
    private static final Map<String, Integer> PIECES = Map.of(
        "ingot", 1, "pickaxe", 3, "boots", 4, "helmet", 5, "leggings", 7, "chestplate", 8, "diamond", 1);

    private static final int STONE_TIER = 2;
    private static final int IRON_TIER = 3;
    /** What a trip into the mine should start with: a table and handles and fuel for later. */
    private static final int PACKED_STICKS = 8;
    private static final int PACKED_PLANKS = 8;
    private static final int FURNACE_COBBLESTONE = 8;
    /** Heights at which a tunnel is most likely to meet the ore. */
    private static final Map<String, Integer> DEPTHS = Map.of("stone", -64, "iron_ore", 16, "diamond_ore", -54);

    /** Kinds of blocks that some plan may want to mine. */
    public static Set<String> sources() {
        return DEPTHS.keySet();
    }

    public static boolean supports(String item) {
        return KNOWN.contains(item);
    }

    public static int effort(String item) {
        int index = KNOWN.indexOf(item);
        return index < 0 ? Integer.MAX_VALUE : index;
    }

    /** An empty list means that no safe step is known. */
    public List<Task> next(String item, NeedWorld world) {
        if (!supports(item)) return List.of();
        if (item.equals(TABLE)) return WorkSteps.withPlanks(world, 4, craft(TABLE));
        if (item.equals(COBBLESTONE)) return cobblestone(world, 1);
        if (item.equals("minecraft:stone_pickaxe")) return stonePickaxe(world);

        int pieces = PIECES.get(item.substring(item.lastIndexOf(item.contains("_") ? '_' : ':') + 1));
        if (item.contains("diamond")) {
            if (world.count("minecraft:diamond") < pieces) {
                if (tier(world.carried()) < IRON_TIER) return next(IRON_PICKAXE, world);
                return mine(world, "diamond_ore", pieces - world.count("minecraft:diamond"));
            }
        } else {
            int missing = pieces - world.count("minecraft:iron_ingot");
            if (missing > 0) return ironIngots(world, missing);
        }
        boolean needsHandle = item.endsWith("_pickaxe") && world.count(STICK) < 2;
        return WorkSteps.withPlanks(world, WorkSteps.tablePlanks(world) + (needsHandle ? 2 : 0), craft(item));
    }

    private List<Task> cobblestone(NeedWorld world, int missing) {
        if (tier(world.carried()) == 0) return WorkSteps.craftTool(world, "pickaxe", 3, 2);
        return mine(world, "stone", missing);
    }

    private List<Task> stonePickaxe(NeedWorld world) {
        int missing = 3 - world.count(COBBLESTONE);
        return missing > 0 ? cobblestone(world, missing) : WorkSteps.craftTool(world, "pickaxe", 3, 2);
    }

    private List<Task> ironIngots(NeedWorld world, int missing) {
        int ore = missing - world.count("minecraft:raw_iron");
        if (ore > 0) {
            return tier(world.carried()) < STONE_TIER ? stonePickaxe(world) : mine(world, "iron_ore", ore);
        }
        if (!world.furnaceNearby() && world.count(FURNACE) == 0) {
            int cobblestone = FURNACE_COBBLESTONE - world.count(COBBLESTONE);
            return cobblestone > 0 ? cobblestone(world, cobblestone)
                : WorkSteps.withPlanks(world, WorkSteps.tablePlanks(world), craft(FURNACE));
        }
        Task smelt = WorkSteps.quantified("smelt", "item", "minecraft:iron_ingot", missing);
        // One plank smelts one and a half items, so one per item is always enough.
        return WorkSteps.hasCoal(world) ? List.of(smelt) : WorkSteps.withPlanks(world, missing, smelt);
    }

    private List<Task> mine(NeedWorld world, String source, int missing) {
        NeedWorld.Vein vein = world.sources().get(source);
        if (vein != null) {
            return List.of(new Task("search_resource", Map.of("resource", vein.block())),
                WorkSteps.quantified("gather", "resource", vein.block(), Math.min(missing, vein.count())));
        }
        if (!source.equals("stone") && !world.underground()) {
            List<Task> packing = pack(world);
            if (!packing.isEmpty()) return packing;
        }
        if (source.equals("diamond_ore") && world.count("minecraft:stone_pickaxe") == 0
                && world.count(COBBLESTONE) >= 3) return WorkSteps.craftTool(world, "pickaxe", 3, 2);
        if (!world.canDig()) return WorkSteps.explore(world);
        return List.of(new Task("prospect", Map.of("resource", "minecraft:" + source, "depth", DEPTHS.get(source))));
    }

    private static List<Task> pack(NeedWorld world) {
        int table = WorkSteps.tablePlanks(world);
        int sticks = world.count(STICK) >= PACKED_STICKS ? 0 : PACKED_STICKS / 2;
        if (table > 0) return WorkSteps.withPlanks(world, table + sticks + PACKED_PLANKS, craft(TABLE));
        if (sticks > 0) {
            return WorkSteps.withPlanks(world, sticks + PACKED_PLANKS,
                WorkSteps.quantified("craft", "item", STICK, PACKED_STICKS));
        }
        return WorkSteps.planks(world) >= PACKED_PLANKS ? List.of() : WorkSteps.withPlanks(world, PACKED_PLANKS, null);
    }

    /** 0 none, 1 wood, 2 stone, 3 iron, 4 diamond: what the best carried pickaxe can mine. */
    private static int tier(Map<String, Integer> carried) {
        if (carried.containsKey("minecraft:diamond_pickaxe") || carried.containsKey("minecraft:netherite_pickaxe")) return 4;
        if (carried.containsKey(IRON_PICKAXE)) return IRON_TIER;
        if (carried.containsKey("minecraft:stone_pickaxe") || carried.containsKey("minecraft:copper_pickaxe")) return STONE_TIER;
        return carried.containsKey("minecraft:wooden_pickaxe") || carried.containsKey("minecraft:golden_pickaxe") ? 1 : 0;
    }

    private static Task craft(String item) {
        return WorkSteps.quantified("craft", "item", item, 1);
    }
}
