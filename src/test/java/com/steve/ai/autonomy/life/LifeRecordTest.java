package com.steve.ai.autonomy.life;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LifeRecordTest {
    private static final BlockPos SPOT = new BlockPos(5, 60, -7);
    private final LifeRecord life = new LifeRecord();

    @Test
    void returnsAfterTheDelay() {
        assertEquals(1_600, life.recordDeath(SPOT, "minecraft:overworld", 1_000, 600, 3));
    }

    @Test
    void theFourthDeathOfADayWaitsForTheNextDay() {
        for (int i = 0; i < 3; i++) life.recordDeath(SPOT, "minecraft:overworld", 1_000 + i, 600, 3);
        assertEquals(24_000, life.recordDeath(SPOT, "minecraft:overworld", 5_000, 600, 3));
        assertEquals(24_700, life.recordDeath(SPOT, "minecraft:overworld", 24_100, 600, 3), "a new day starts at zero");
    }

    @Test
    void lostItemsAreWorthFetchingForFiveMinutes() {
        assertFalse(life.hasLostItems(0, 6_000));
        life.recordDeath(SPOT, "minecraft:overworld", 1_000, 600, 3);
        assertTrue(life.hasLostItems(7_000, 6_000));
        assertFalse(life.hasLostItems(7_001, 6_000));
        life.forgetLostItems();
        assertFalse(life.hasLostItems(1_700, 6_000));
        assertEquals(1, life.getDeaths());
    }

    @Test
    void survivesARestart() {
        life.recordDeath(SPOT, "minecraft:the_nether", 1_000, 600, 3);
        life.finishAdvancement("minecraft:story/root");
        life.countGoal(true);
        life.countGoal(false);
        life.countTick(true);
        life.countLlmCall();
        LifeRecord loaded = new LifeRecord();
        loaded.load(life.save());
        assertEquals(SPOT, loaded.getDeathSpot());
        assertEquals("minecraft:the_nether", loaded.getDeathDimension());
        assertTrue(loaded.getAdvancements().contains("minecraft:story/root"));
        assertEquals(life.summary(), loaded.summary());
    }
}
