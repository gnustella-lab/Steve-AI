package com.steve.ai.autonomy.ladder;

import com.steve.ai.action.Task;
import com.steve.ai.autonomy.needs.NeedWorld;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemPlannerTest {
    private static final BlockPos HERE = new BlockPos(0, 64, 0);
    private final ItemPlanner planner = new ItemPlanner();

    private static Map<String, Integer> with(Object... pairs) {
        Map<String, Integer> carried = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) carried.put("minecraft:" + pairs[i], (Integer) pairs[i + 1]);
        return carried;
    }

    private static NeedWorld.Builder world(Object... pairs) {
        return NeedWorld.builder(HERE).carried(with(pairs)).canDig(true);
    }

    private static void first(List<Task> tasks, String action, String key, Object value) {
        assertFalse(tasks.isEmpty(), "a step was expected");
        assertEquals(action, tasks.get(0).getAction(), tasks.toString());
        assertEquals(value, tasks.get(0).getParameter(key), tasks.toString());
    }

    @Test
    void knowsItsOwnLimits() {
        assertTrue(ItemPlanner.supports("minecraft:iron_pickaxe"));
        assertFalse(ItemPlanner.supports("minecraft:lava_bucket"));
        assertFalse(ItemPlanner.supports("minecraft:elytra"));
        assertTrue(planner.next("minecraft:elytra", world().build()).isEmpty());
    }

    @Test
    void craftsATableFromPlanks() {
        first(planner.next("minecraft:crafting_table", world("oak_planks", 4).build()),
            "craft", "item", "minecraft:crafting_table");
    }

    @Test
    void stoneNeedsAPickaxeFirst() {
        first(planner.next("minecraft:cobblestone", world("oak_planks", 12).build()),
            "craft", "item", "minecraft:wooden_pickaxe");
        first(planner.next("minecraft:cobblestone",
                world("wooden_pickaxe", 1).source("minecraft:stone", 5).build()),
            "search_resource", "resource", "minecraft:stone");
    }

    @Test
    void digsForStoneThatIsNotInSight() {
        first(planner.next("minecraft:cobblestone", world("wooden_pickaxe", 1).build()),
            "prospect", "resource", "minecraft:stone");
    }

    @Test
    void packsForTheMineBeforeGoingDown() {
        var tasks = planner.next("minecraft:iron_ingot",
            world("stone_pickaxe", 1, "cobblestone", 20).nearestLog("minecraft:oak_log").build());
        first(tasks, "search_resource", "resource", "minecraft:oak_log");
        first(planner.next("minecraft:iron_ingot", world("stone_pickaxe", 1, "cobblestone", 20,
            "oak_planks", 30).build()), "craft", "item", "minecraft:crafting_table");
        first(planner.next("minecraft:iron_ingot", world("stone_pickaxe", 1, "cobblestone", 20,
            "oak_planks", 30, "crafting_table", 1).build()), "craft", "item", "minecraft:stick");
    }

    @Test
    void anEquippedSteveProspectsForIron() {
        var tasks = planner.next("minecraft:iron_ingot", world("stone_pickaxe", 1, "crafting_table", 1,
            "stick", 8, "oak_planks", 8, "cobblestone", 20).build());
        first(tasks, "prospect", "resource", "minecraft:iron_ore");
    }

    @Test
    void ironInSightIsMinedWithoutPacking() {
        var tasks = planner.next("minecraft:iron_ingot",
            world("stone_pickaxe", 1).source("minecraft:deepslate_iron_ore", 4).build());
        first(tasks, "search_resource", "resource", "minecraft:deepslate_iron_ore");
        assertEquals("gather", tasks.get(1).getAction());
        assertEquals(1, tasks.get(1).getIntParameter("quantity", 0));
    }

    @Test
    void theWoodenPickaxeIsNotEnoughForIron() {
        first(planner.next("minecraft:iron_ingot", world("wooden_pickaxe", 1, "cobblestone", 3, "stick", 2,
            "crafting_table", 1).source("minecraft:iron_ore", 1).build()), "craft", "item", "minecraft:stone_pickaxe");
    }

    @Test
    void aBrokenPickaxeIsReplacedInTheMine() {
        first(planner.next("minecraft:iron_ingot", world("cobblestone", 40, "stick", 6, "crafting_table", 1)
            .underground(true).build()), "craft", "item", "minecraft:stone_pickaxe");
    }

    @Test
    void woodIsFetchedFromTheSurface() {
        first(planner.next("minecraft:iron_ingot", world("cobblestone", 40).underground(true).build()),
            "surface", "none", null);
    }

    @Test
    void smeltsWhatItCarries() {
        first(planner.next("minecraft:iron_ingot", world("raw_iron", 1, "cobblestone", 8, "crafting_table", 1,
            "coal", 1).build()), "craft", "item", "minecraft:furnace");
        first(planner.next("minecraft:iron_ingot", world("raw_iron", 1, "furnace", 1, "coal", 1).build()),
            "smelt", "item", "minecraft:iron_ingot");
        first(planner.next("minecraft:iron_ingot", world("raw_iron", 1, "furnaceless", 1, "coal", 1)
            .furnaceNearby(true).build()), "smelt", "item", "minecraft:iron_ingot");
    }

    @Test
    void planksBurnWhenThereIsNoCoal() {
        first(planner.next("minecraft:iron_ingot", world("raw_iron", 1, "furnace", 1, "birch_planks", 2).build()),
            "smelt", "item", "minecraft:iron_ingot");
        first(planner.next("minecraft:iron_ingot", world("raw_iron", 1, "furnace", 1)
            .nearestLog("minecraft:oak_log").build()), "search_resource", "resource", "minecraft:oak_log");
    }

    @Test
    void theIronPickaxeCollectsAllItsIronBeforeSmelting() {
        first(planner.next("minecraft:iron_pickaxe", world("raw_iron", 1, "furnace", 1, "coal", 1,
            "stone_pickaxe", 1).source("minecraft:iron_ore", 2).build()),
            "search_resource", "resource", "minecraft:iron_ore");
        first(planner.next("minecraft:iron_pickaxe", world("iron_ingot", 1, "raw_iron", 2, "furnace", 1,
            "coal", 1).build()), "smelt", "item", "minecraft:iron_ingot");
        first(planner.next("minecraft:iron_pickaxe", world("iron_ingot", 3, "stick", 2,
            "crafting_table", 1).build()), "craft", "item", "minecraft:iron_pickaxe");
    }

    @Test
    void movesOnWhenItCannotDigHere() {
        BlockPos elsewhere = new BlockPos(24, 64, 0);
        first(planner.next("minecraft:cobblestone", world("wooden_pickaxe", 1).canDig(false)
            .exploreTarget(elsewhere).build()), "pathfind", "x", 24);
        first(planner.next("minecraft:cobblestone", world("wooden_pickaxe", 1).canDig(false).underground(true)
            .build()), "surface", "none", null);
    }

    @Test
    void theIronPickaxeIsSavedForTheDiamonds() {
        Object[] kit = {"iron_pickaxe", 1, "crafting_table", 1, "stick", 10, "oak_planks", 8, "cobblestone", 20};
        first(planner.next("minecraft:diamond", world(kit).build()), "craft", "item", "minecraft:stone_pickaxe");
        Object[] ready = java.util.Arrays.copyOf(kit, kit.length + 2);
        ready[kit.length] = "stone_pickaxe";
        ready[kit.length + 1] = 1;
        first(planner.next("minecraft:diamond", world(ready).build()), "prospect", "resource", "minecraft:diamond_ore");
    }

    @Test
    void minesStoneForTheFurnaceEvenWithIronInSight() {
        first(planner.next("minecraft:iron_ingot", world("raw_iron", 1, "stone_pickaxe", 1, "crafting_table", 1)
            .source("minecraft:iron_ore", 3).source("minecraft:stone", 2).build()),
            "search_resource", "resource", "minecraft:stone");
    }
}
