package com.steve.ai.autonomy.needs;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BelongingsTest {
    @Test
    void junkIsExcessInFull() {
        assertEquals(Map.of("minecraft:gravel", 70),
            Belongings.excess(Map.of("minecraft:gravel", 70), Set.of()));
    }

    @Test
    void workingMaterialsKeepAReserve() {
        assertEquals(Map.of("minecraft:cobblestone", 68),
            Belongings.excess(Map.of("minecraft:cobblestone", 100, "minecraft:torch", 10), Set.of()));
    }

    @Test
    void toolsAndFoodAreNeverPutAway() {
        assertEquals(Map.of(), Belongings.excess(
            Map.of("minecraft:iron_pickaxe", 1, "minecraft:bread", 30),
            Set.of("minecraft:iron_pickaxe", "minecraft:bread")));
    }

    @Test
    void keepsTheMetalForTheNextTools() {
        assertEquals(Map.of("minecraft:raw_iron", 6), Belongings.excess(
            Map.of("minecraft:raw_iron", 30, "minecraft:iron_ingot", 5, "minecraft:diamond", 3), Set.of()));
    }
}
