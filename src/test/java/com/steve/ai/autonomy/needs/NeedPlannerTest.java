package com.steve.ai.autonomy.needs;

import com.steve.ai.action.Task;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NeedPlannerTest {
    private static final BlockPos HERE = new BlockPos(0, 64, 0);
    private static final BlockPos FAR = new BlockPos(24, 64, 0);
    private final NeedPlanner planner = new NeedPlanner();

    private static NeedWorld.Builder world(Map<String, Integer> carried) {
        return NeedWorld.builder(HERE).carried(carried);
    }

    private static void assertStep(List<Task> tasks, int index, String action, String key, Object value) {
        assertTrue(tasks.size() > index, "expected step " + index + " in " + tasks);
        assertEquals(action, tasks.get(index).getAction());
        assertEquals(value, tasks.get(index).getParameter(key));
    }

    // ── Kit ─────────────────────────────────────────────────────────

    @Test
    void aFullSteveTakesItHome() {
        var full = world(Map.of("minecraft:gravel", 640, "minecraft:chest", 1)).excess(Map.of("minecraft:gravel", 640))
            .chestSpot(new BlockPos(1, 64, 0)).hop(FAR);
        assertStep(planner.next(Need.SPACE, full.build()), 0, "pathfind", "x", 24);
        assertEquals("surface", planner.next(Need.SPACE, full.underground(true).build()).get(0).getAction());
        assertEquals("place", planner.next(Need.SPACE, full.underground(false).hop(null).build()).get(0).getAction());
    }

    @Test
    void aChestThatIsTooFarToWalkToIsNotApproachedInOneGo() {
        var far = world(Map.of("minecraft:gravel", 640)).excess(Map.of("minecraft:gravel", 640))
            .chest(new BlockPos(98, 70, 0));
        assertEquals("surface", planner.next(Need.SPACE, far.underground(true).build()).get(0).getAction());
        assertStep(planner.next(Need.SPACE, far.underground(false).exploreTarget(FAR).build()), 0, "pathfind", "x", 24);
        assertEquals(List.of(), planner.next(Need.SPACE, far.exploreTarget(null).build()));
    }

    @Test
    void emptyHandedSteveWalksToATreeThenChopsIt() {
        var tasks = planner.next(Need.KIT, world(Map.of()).nearestLog("minecraft:birch_log").build());
        assertStep(tasks, 0, "search_resource", "resource", "minecraft:birch_log");
        assertStep(tasks, 1, "gather", "resource", "minecraft:birch_log");
        assertEquals(3, tasks.get(1).getIntParameter("quantity", 0));
    }

    @Test
    void logsBecomePlanksOfTheSameWood() {
        var tasks = planner.next(Need.KIT, world(Map.of("minecraft:birch_log", 3)).build());
        assertStep(tasks, 0, "craft", "item", "minecraft:birch_planks");
        assertEquals(12, tasks.get(0).getIntParameter("quantity", 0));
    }

    @Test
    void enoughPlanksBecomeAPickaxe() {
        var tasks = planner.next(Need.KIT, world(Map.of("minecraft:birch_planks", 12)).build());
        assertStep(tasks, 0, "craft", "item", "minecraft:wooden_pickaxe");
    }

    @Test
    void cobblestoneUpgradesThePickaxe() {
        var tasks = planner.next(Need.KIT, world(Map.of("minecraft:cobblestone", 3,
            "minecraft:stick", 2, "minecraft:crafting_table", 1)).build());
        assertStep(tasks, 0, "craft", "item", "minecraft:stone_pickaxe");
    }

    @Test
    void swordFollowsAHealthyPickaxe() {
        var tasks = planner.next(Need.KIT, world(Map.of("minecraft:oak_planks", 3,
            "minecraft:stick", 2, "minecraft:crafting_table", 1)).pickaxe(1.0).build());
        assertStep(tasks, 0, "craft", "item", "minecraft:wooden_sword");
    }

    @Test
    void noTreeInSightMeansExploring() {
        var tasks = planner.next(Need.KIT, world(Map.of()).exploreTarget(FAR).build());
        assertStep(tasks, 0, "pathfind", "x", 24);
    }

    @Test
    void noOptionLeftReturnsNoPlan() {
        assertEquals(List.of(), planner.next(Need.KIT, world(Map.of()).build()));
    }

    // ── Food and health ─────────────────────────────────────────────

    @Test
    void foodOnTheGroundComesFirst() {
        var tasks = planner.next(Need.FOOD, world(Map.of()).foodDrop("minecraft:beef", 2)
            .huntable("cow").build());
        assertStep(tasks, 0, "pickup_item", "item", "minecraft:beef");
        assertEquals(2, tasks.get(0).getIntParameter("quantity", 0));
    }

    @Test
    void rawMeatIsCookedWhenFurnaceAndFuelAreAtHand() {
        var tasks = planner.next(Need.FOOD, world(Map.of("minecraft:beef", 3, "minecraft:coal", 1))
            .furnaceNearby(true).huntable("cow").build());
        assertStep(tasks, 0, "smelt", "item", "minecraft:cooked_beef");
        assertEquals(3, tasks.get(0).getIntParameter("quantity", 0));
    }

    @Test
    void furnaceIsCraftedWhenEverythingElseIsReadyToCook() {
        var tasks = planner.next(Need.FOOD, world(Map.of("minecraft:beef", 3, "minecraft:coal", 1,
            "minecraft:cobblestone", 8, "minecraft:crafting_table", 1)).huntable("cow").build());
        assertStep(tasks, 0, "craft", "item", "minecraft:furnace");
    }

    @Test
    void withoutFuelSteveKeepsHunting() {
        var tasks = planner.next(Need.FOOD, world(Map.of("minecraft:beef", 3))
            .furnaceNearby(true).huntable("cow").build());
        assertStep(tasks, 0, "attack", "target", "cow");
    }

    @Test
    void hurtSteveEatsWhatHeCarries() {
        var tasks = planner.next(Need.HEALTH, world(Map.of("minecraft:bread", 1))
            .bestFood("minecraft:bread").build());
        assertStep(tasks, 0, "consume_item", "item", "minecraft:bread");
    }

    @Test
    void hurtSteveWithoutFoodLooksForSome() {
        var tasks = planner.next(Need.HEALTH, world(Map.of()).huntable("pig").build());
        assertStep(tasks, 0, "attack", "target", "pig");
    }

    // ── Shelter ─────────────────────────────────────────────────────

    @Test
    void shelterIsBuiltOnceThereAreEnoughBlocks() {
        var tasks = planner.next(Need.SHELTER, world(Map.of("minecraft:dirt", 5,
            "minecraft:cobblestone", 4)).missingWalls(9).build());
        assertEquals("shelter", tasks.get(0).getAction());
    }

    @Test
    void shelterWaitsUntilSteveIsOnDryLand() {
        var tasks = planner.next(Need.SHELTER, world(Map.of("minecraft:dirt", 12))
            .missingWalls(9).hop(new BlockPos(7, 64, 0)).build());
        assertStep(tasks, 0, "pathfind", "x", 7);
    }

    @Test
    void shelterGathersOnlyTheMissingBlocks() {
        var tasks = planner.next(Need.SHELTER, world(Map.of("minecraft:dirt", 5))
            .missingWalls(9).nearestFill("minecraft:grass_block").build());
        assertStep(tasks, 0, "gather", "resource", "minecraft:grass_block");
        assertEquals(4, tasks.get(0).getIntParameter("quantity", 0));
    }

    // ── Space ───────────────────────────────────────────────────────

    @Test
    void excessGoesIntoTheKnownChest() {
        var tasks = planner.next(Need.SPACE, world(Map.of("minecraft:cobblestone", 100))
            .excess(Map.of("minecraft:cobblestone", 68)).chest(HERE.east()).build());
        assertStep(tasks, 0, "deposit_item", "item", "minecraft:cobblestone");
        assertEquals(68, tasks.get(0).getIntParameter("quantity", 0));
    }

    @Test
    void distantChestIsReachedFirst() {
        var tasks = planner.next(Need.SPACE, world(Map.of("minecraft:cobblestone", 100))
            .excess(Map.of("minecraft:cobblestone", 68)).chest(FAR).build());
        assertStep(tasks, 0, "pathfind", "x", 24);
        assertStep(tasks, 1, "deposit_item", "item", "minecraft:cobblestone");
    }

    @Test
    void carriedChestIsPlacedWhenThereIsNone() {
        var tasks = planner.next(Need.SPACE, world(Map.of("minecraft:chest", 1))
            .excess(Map.of("minecraft:gravel", 64)).chestSpot(HERE.north()).build());
        assertStep(tasks, 0, "place", "block", "minecraft:chest");
        assertStep(tasks, 0, "place", "z", -1);
    }

    @Test
    void missingChestIsCraftedFromPlanks() {
        var tasks = planner.next(Need.SPACE, world(Map.of("minecraft:oak_planks", 12))
            .excess(Map.of("minecraft:gravel", 64)).chestSpot(HERE.north()).build());
        assertStep(tasks, 0, "craft", "item", "minecraft:chest");
    }
}
