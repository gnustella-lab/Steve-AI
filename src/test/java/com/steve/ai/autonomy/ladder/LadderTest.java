package com.steve.ai.autonomy.ladder;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LadderTest {
    private static Rung rung(String id, String parent, int depth, String... items) {
        return new Rung(id, parent, depth, items.length == 0 ? List.of() : List.of(List.of(items)));
    }

    private static final Rung TABLE = rung("root", null, 0, "minecraft:crafting_table");
    private static final Rung STONE = rung("stone", "root", 1, "minecraft:cobblestone");
    private static final Rung INGOT = rung("ingot", "stone", 2, "minecraft:iron_ingot");
    private static final Rung ARMOR = rung("armor", "ingot", 3, "minecraft:iron_boots", "minecraft:iron_helmet");
    private static final Rung TOOLS = rung("tools", "ingot", 3, "minecraft:iron_pickaxe");
    private static final Rung NETHER = rung("nether", "ingot", 3);
    private static final Rung AFTER_NETHER = rung("after", "nether", 4, "minecraft:diamond");
    private static final List<Rung> ALL = List.of(AFTER_NETHER, NETHER, ARMOR, TOOLS, INGOT, STONE, TABLE);

    @Test
    void startsAtTheRoot() {
        assertEquals("root", Ladder.next(ALL, Set.of(), Set.of()).orElseThrow().id());
    }

    @Test
    void waitsForTheParent() {
        assertEquals("stone", Ladder.next(ALL, Set.of("root"), Set.of()).orElseThrow().id());
    }

    @Test
    void takesTheCheaperOfTwoEquallyDeepRungs() {
        assertEquals("tools", Ladder.next(ALL, Set.of("root", "stone", "ingot"), Set.of()).orElseThrow().id());
    }

    @Test
    void aRungOnCooldownDoesNotBlockItsSiblings() {
        assertEquals("armor",
            Ladder.next(ALL, Set.of("root", "stone", "ingot"), Set.of("tools")).orElseThrow().id());
    }

    @Test
    void unsupportedRungsAreSteppedOverNotGuessed() {
        assertEquals("after", Ladder.next(ALL,
            Set.of("root", "stone", "ingot", "tools", "armor"), Set.of()).orElseThrow().id());
    }

    @Test
    void endsWhenNothingIsLeft() {
        assertTrue(Ladder.next(ALL, Set.of("root", "stone", "ingot", "tools", "armor", "after"), Set.of()).isEmpty());
    }

    @Test
    void theGoalIsTheCheapestItemOfAnUnmetRequirement() {
        assertEquals("minecraft:iron_boots", ARMOR.cheapestItem());
        assertTrue(new Rung("odd", null, 0, List.of(List.of("minecraft:elytra"))).cheapestItem() == null);
    }
}
