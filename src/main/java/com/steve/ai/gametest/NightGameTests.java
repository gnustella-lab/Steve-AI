package com.steve.ai.gametest;

import com.steve.ai.SteveMod;
import com.steve.ai.autonomy.AutonomyMode;
import com.steve.ai.autonomy.needs.Shelter;
import com.steve.ai.entity.SteveEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Changes the world clock, so it has its own namespace and must run without other tests. */
@SteveGameTestNamespace("steve_night")
public final class NightGameTests {
    private NightGameTests() {
    }

    /** The clock is shared by every running test and is saved with the test world. */
    static void setTime(GameTestHelper helper, String time) {
        var server = helper.getLevel().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set " + time);
    }

    @SteveGameTest(structure = "steve:empty", padding = 16, maxTicks = 1_500)
    public static void steveSitsOutTheNightAndTakesHisWallsBack(GameTestHelper helper) {
        for (BlockPos floor : BlockPos.betweenClosed(new BlockPos(-3, 0, -3), new BlockPos(3, 0, 3))) {
            helper.setBlock(floor.immutable(), Blocks.STONE);
            // The server fences in the empty template; those barriers would serve as walls.
            for (int y = 1; y <= 3; y++) helper.setBlock(floor.above(y), Blocks.AIR);
        }
        SteveEntity steve = new SteveEntity(SteveMod.STEVE_ENTITY.get(), helper.getLevel());
        steve.setSteveName("NightSteve");
        // Off-center on purpose: Steve has to step into the middle before he can close the walls.
        steve.setPos(Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(0, 1, 0))).add(0.3, 0, 0.3));
        steve.getAutonomyController().setPlanner(context -> {
            throw new AssertionError("Shelter must not call the LLM");
        });
        steve.getSteveInventory().insert(new ItemStack(Items.DIRT, 12));
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_PICKAXE));
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_SWORD));
        steve.getSteveInventory().insert(new ItemStack(Items.BREAD, 16));
        helper.getLevel().addFreshEntity(steve);
        setTime(helper, "18000");
        steve.getAutonomyController().setMode(AutonomyMode.PROACTIVE);

        helper.runAfterDelay(500, () -> {
            helper.assertTrue(Shelter.isInside(steve), "Steve must be walled in during the night");
            helper.assertTrue(steve.getSteveInventory().count(Items.DIRT) == 3, "Nine blocks are enough");
            steve.setHealth(10);
        });
        helper.runAfterDelay(600, () -> {
            helper.assertTrue(steve.getHealth() > 10, "Steve may eat inside");
            helper.assertTrue(Shelter.isInside(steve), "Eating must not open the shelter");
            setTime(helper, "1000");
        });
        helper.runAfterDelay(800, () -> {
            helper.assertTrue(!steve.getMemory().getNeeds().hasShelter(), "The shelter must be gone in the morning");
            helper.assertTrue(steve.getSteveInventory().count(Items.DIRT) == 12, "All blocks must be back");
            helper.succeed();
        });
    }
}
