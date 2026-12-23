package com.steve.ai.gametest;

import com.steve.ai.SteveMod;
import com.steve.ai.autonomy.AutonomyMode;
import com.steve.ai.entity.SteveEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Sets the clock to dusk, so it has its own namespace and must run without other tests. */
@SteveGameTestNamespace("steve_dusk")
public final class DuskGameTests {
    private DuskGameTests() {
    }

    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 1_500)
    public static void steveIsHomeBeforeDark(GameTestHelper helper) {
        for (int x = -3; x <= 60; x++) {
            for (int z = -3; z <= 3; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                boolean rim = x == -3 || x == 60 || Math.abs(z) == 3;
                for (int y = 1; y <= 3; y++) {
                    helper.setBlock(new BlockPos(x, y, z), rim ? Blocks.BARRIER : Blocks.AIR);
                }
            }
        }
        ChunkPos.rangeClosed(ChunkPos.containing(helper.absolutePos(new BlockPos(-3, 0, -3))),
                ChunkPos.containing(helper.absolutePos(new BlockPos(60, 0, 3))))
            .forEach(chunk -> helper.getLevel().setChunkForced(chunk.x(), chunk.z(), true));
        SteveEntity steve = new SteveEntity(SteveMod.STEVE_ENTITY.get(), helper.getLevel());
        steve.setSteveName("DuskSteve");
        steve.setPos(Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(0, 1, 0))));
        BlockPos home = helper.absolutePos(new BlockPos(50, 1, 0));
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_PICKAXE));
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_SWORD));
        steve.getSteveInventory().insert(new ItemStack(Items.BREAD, 16));
        helper.getLevel().addFreshEntity(steve);
        steve.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        steve.getMemory().getNeeds().setHome(home, "minecraft:overworld");
        NightGameTests.setTime(helper, "11500");
        helper.succeedWhen(() -> helper.assertTrue(steve.blockPosition().closerThan(home, 12),
            "Steve must walk home before dark; he is at " + steve.blockPosition().toShortString()));
    }
}
