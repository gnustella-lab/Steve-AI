package com.steve.ai.gametest;

import com.steve.ai.SteveMod;
import com.steve.ai.entity.SteveEntity;
import com.steve.ai.llm.ResponseParser;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/** Uses an injected planner in place of the LLM, so the config must allow LLM calls. */
@SteveGameTestNamespace("steve_skills")
public final class SkillGameTests {
    private static final String ORDER = "Get me 1 bread";

    private SkillGameTests() {
    }

    @SteveGameTest(structure = "steve:empty", padding = 16, maxTicks = 1_200)
    public static void theFourthTimeNeedsNoLlmCall(GameTestHelper helper) {
        helper.setBlock(new BlockPos(0, 0, 0), Blocks.STONE);
        SteveEntity steve = new SteveEntity(SteveMod.STEVE_ENTITY.get(), helper.getLevel());
        steve.setSteveName("SkillSteve");
        steve.setPos(Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(0, 1, 0))));
        steve.setNoGravity(true);
        steve.getSteveInventory().insert(new ItemStack(Items.WHEAT, 12));
        steve.getSteveInventory().insert(new ItemStack(Items.CRAFTING_TABLE));
        AtomicInteger calls = new AtomicInteger();
        steve.getAutonomyController().setPlanner(context -> {
            calls.incrementAndGet();
            return CompletableFuture.completedFuture(ResponseParser.parseAIResponse(
                "{\"decision\":\"act\",\"summary\":\"Bake\",\"goalStatus\":\"in_progress\",\"tasks\":["
                    + "{\"action\":\"craft\",\"parameters\":{\"item\":\"bread\",\"quantity\":1}}]}"));
        });
        helper.getLevel().addFreshEntity(steve);
        steve.getAutonomyController().submitUserGoal(ORDER, null);
        int[] baked = new int[1];
        helper.succeedWhen(() -> {
            if (steve.getAutonomyController().getActiveGoal() == null
                    && steve.getSteveInventory().remove(Items.BREAD, 1) == 1 && ++baked[0] < 4) {
                steve.getAutonomyController().submitUserGoal(ORDER, null);
            }
            helper.assertTrue(baked[0] == 4, "Bread must be made four times, not " + baked[0]);
            helper.assertTrue(calls.get() == 3, "The fourth time must use the learned skill; calls: " + calls.get());
        });
    }
}
