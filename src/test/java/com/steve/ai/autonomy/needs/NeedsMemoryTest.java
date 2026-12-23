package com.steve.ai.autonomy.needs;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NeedsMemoryTest {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final BlockPos HOME = new BlockPos(10, 64, -20);

    @Test
    void survivesASaveAndLoad() {
        NeedsMemory memory = new NeedsMemory();
        memory.setHome(HOME, OVERWORLD);
        memory.setChest(HOME.east());
        memory.addShelterBlock(HOME.above(2));
        memory.addShelterBlock(HOME.north());
        assertTrue(memory.tryUseLlmCall(3, 1));

        CompoundTag tag = memory.save();
        NeedsMemory loaded = new NeedsMemory();
        loaded.load(tag);

        assertTrue(loaded.isNearHome(HOME.east(5), OVERWORLD, 128));
        assertEquals(HOME.east(), loaded.getChest());
        assertEquals(List.of(HOME.above(2), HOME.north()), loaded.getShelter());
        assertFalse(loaded.tryUseLlmCall(3, 1), "The daily budget must not reset on restart");
    }

    @Test
    void loadingAnEmptyTagForgetsEverything() {
        NeedsMemory memory = new NeedsMemory();
        memory.setChest(HOME);
        memory.addShelterBlock(HOME);
        memory.load(new CompoundTag());
        assertNull(memory.getChest());
        assertEquals(List.of(), memory.getShelter());
    }

    @Test
    void homeIsBoundedByRadiusAndDimension() {
        NeedsMemory memory = new NeedsMemory();
        assertFalse(memory.isNearHome(HOME, OVERWORLD, 128), "Without a home nothing is near it");
        memory.setHome(HOME, OVERWORLD);
        assertTrue(memory.isNearHome(HOME.east(128), OVERWORLD, 128));
        assertFalse(memory.isNearHome(HOME.east(129), OVERWORLD, 128));
        assertFalse(memory.isNearHome(HOME, "minecraft:the_nether", 128));
    }

    @Test
    void llmBudgetIsPerDay() {
        NeedsMemory memory = new NeedsMemory();
        assertTrue(memory.tryUseLlmCall(1, 2));
        assertTrue(memory.tryUseLlmCall(1, 2));
        assertFalse(memory.tryUseLlmCall(1, 2));
        assertTrue(memory.tryUseLlmCall(2, 2));
        assertFalse(memory.tryUseLlmCall(2, 0));
    }

    @Test
    void remembersEveryChestHePutDown() {
        NeedsMemory memory = new NeedsMemory();
        memory.setHome(HOME, "minecraft:overworld");
        memory.setChest(HOME.east());
        memory.setChest(HOME.west());
        memory.setHome(HOME.north(), "minecraft:overworld");
        NeedsMemory loaded = new NeedsMemory();
        loaded.load(memory.save());
        assertEquals(java.util.Set.of(HOME.east(), HOME.west()), loaded.getPlacedChests());
    }

    @Test
    void deadEndsAreRememberedApartFromUnreachablePlaces() {
        NeedsMemory memory = new NeedsMemory();
        memory.addDeadEnd(new BlockPos(0, 60, 0));
        memory.addUnreachable(new BlockPos(50, 60, 0));
        memory.forgetUnreachable();
        assertTrue(memory.isDeadEnd(new BlockPos(2, 60, 0)));
        assertFalse(memory.isDeadEnd(new BlockPos(10, 60, 0)));
        assertFalse(memory.isUnreachable(new BlockPos(50, 60, 0)));
        for (int i = 1; i <= 32; i++) memory.addDeadEnd(new BlockPos(i * 100, 60, 0));
        assertFalse(memory.isDeadEnd(new BlockPos(0, 60, 0)), "The oldest one makes room");
    }
}
