package com.steve.ai.gametest;

import com.steve.ai.SteveMod;
import com.steve.ai.action.Task;
import com.steve.ai.action.actions.BaseAction;
import com.steve.ai.action.actions.CombatAction;
import com.steve.ai.action.actions.GatherResourceAction;
import com.steve.ai.action.actions.SearchResourceAction;
import com.steve.ai.autonomy.AgentGoal;
import com.steve.ai.autonomy.AutonomyMode;
import com.steve.ai.autonomy.GoalStatus;
import com.steve.ai.autonomy.needs.Need;
import com.steve.ai.autonomy.needs.NeedGoal;
import com.steve.ai.autonomy.needs.NeedReadings;
import com.steve.ai.autonomy.needs.NeedScores;
import com.steve.ai.autonomy.needs.NeedSensor;
import com.steve.ai.autonomy.needs.ReflexPolicy;
import com.steve.ai.entity.SteveEntity;
import com.steve.ai.security.ActionPermission;
import com.steve.ai.security.PermissionManager;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.UUID;

/** Proves in a real server that Steve can look after himself without any LLM call. */
@SteveGameTestNamespace("steve_needs")
public final class NeedsGameTests {
    private NeedsGameTests() {
    }

    /** A stone floor for the scene, fenced in because it floats high above the ground. */
    private static SteveEntity spawnOnFloor(GameTestHelper helper, int minX, int maxX, int minZ, int maxZ) {
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                boolean edge = x == minX || x == maxX || z == minZ || z == maxZ;
                for (int y = 1; y <= 3; y++) {
                    helper.setBlock(new BlockPos(x, y, z), edge ? Blocks.BARRIER : Blocks.AIR);
                }
            }
        }
        NightGameTests.setTime(helper, "6000");
        // Only the test's own chunk ticks by default, and mobs outside it would stand frozen.
        ChunkPos.rangeClosed(ChunkPos.containing(helper.absolutePos(new BlockPos(minX, 0, minZ))),
                ChunkPos.containing(helper.absolutePos(new BlockPos(maxX, 0, maxZ))))
            .forEach(chunk -> helper.getLevel().setChunkForced(chunk.x(), chunk.z(), true));
        SteveEntity steve = new SteveEntity(SteveMod.STEVE_ENTITY.get(), helper.getLevel());
        steve.setSteveName("Needs_" + UUID.randomUUID().toString().substring(0, 8));
        steve.setPos(Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(0, 1, 0))));
        steve.setPersistenceRequired();
        steve.getAutonomyController().setPlanner(context -> {
            throw new AssertionError("Needs and reflexes must not call the LLM");
        });
        helper.getLevel().addFreshEntity(steve);
        return steve;
    }

    /** Runs an action directly, so that the test covers the action and nothing else. */
    private static void drive(GameTestHelper helper, BaseAction action) {
        action.start();
        helper.onEachTick(() -> {
            if (!action.isComplete()) action.tick();
        });
    }

    @SteveGameTest(structure = "steve:empty", padding = 48, maxTicks = 600)
    public static void searchReachesABlockTwentyFourBlocksAway(GameTestHelper helper) {
        SteveEntity steve = spawnOnFloor(helper, -2, 26, -2, 2);
        BlockPos target = new BlockPos(24, 1, 0);
        helper.setBlock(target, Blocks.STRIPPED_CHERRY_LOG);
        BaseAction search = new SearchResourceAction(steve,
            new Task("search_resource", Map.of("resource", "stripped_cherry_log")));
        drive(helper, search);
        helper.succeedWhen(() -> {
            helper.assertTrue(search.isComplete() && search.getResult().isSuccess(),
                "Search must find the block and walk to it");
            helper.assertTrue(steve.blockPosition().closerThan(helper.absolutePos(target), 5.0),
                "Steve must be next to the block");
        });
    }

    @SteveGameTest(structure = "steve:empty", padding = 48, maxTicks = 600)
    public static void gathersEveryLogWithinArmsReach(GameTestHelper helper) {
        SteveEntity steve = spawnOnFloor(helper, -2, 4, -2, 2);
        for (int y = 1; y <= 4; y++) helper.setBlock(new BlockPos(2, y, 0), Blocks.STRIPPED_ACACIA_LOG);
        BaseAction gather = new GatherResourceAction(steve,
            new Task("gather", Map.of("resource", "stripped_acacia_log", "quantity", 4)));
        drive(helper, gather);
        helper.succeedWhen(() -> helper.assertTrue(
            steve.getSteveInventory().count(Items.STRIPPED_ACACIA_LOG) == 4,
            "A trunk four blocks tall must be harvested from the ground"));
    }

    @SteveGameTest(structure = "steve:empty", padding = 48, maxTicks = 300)
    public static void fightingWithTheBestWeaponLosesNoItem(GameTestHelper helper) {
        SteveEntity steve = spawnOnFloor(helper, -2, 4, -2, 2);
        steve.getSteveInventory().insert(new ItemStack(Items.DIRT, 5));
        steve.getSteveInventory().insert(new ItemStack(Items.STONE_SWORD));
        helper.spawn(EntityTypes.SLIME, new BlockPos(2, 1, 0));
        BaseAction fight = new CombatAction(steve, new Task("attack", Map.of("target", "slime")));
        drive(helper, fight);
        helper.runAfterDelay(100, () -> {
            helper.assertTrue(steve.getMainHandItem().is(Items.STONE_SWORD),
                "Steve must hold the sword, not " + steve.getMainHandItem());
            helper.assertTrue(steve.getSteveInventory().count(Items.DIRT) == 5, "Dirt must not be lost");
            helper.succeed();
        });
    }

    // ── Needs ───────────────────────────────────────────────────────

    static void growTree(GameTestHelper helper, BlockPos base) {
        for (int y = 0; y < 5; y++) helper.setBlock(base.above(y), Blocks.BIRCH_LOG);
        for (BlockPos leaf : BlockPos.betweenClosed(base.offset(-1, 3, -1), base.offset(1, 4, 1))) {
            if (leaf.getX() != base.getX() || leaf.getZ() != base.getZ()) {
                helper.setBlock(leaf.immutable(), Blocks.BIRCH_LEAVES.defaultBlockState()
                    .setValue(LeavesBlock.DISTANCE, 1));
            }
        }
        helper.setBlock(base.above(5), Blocks.BIRCH_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 1));
    }

    private static void giveTools(SteveEntity steve) {
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_PICKAXE));
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_SWORD));
    }

    private static void giveFood(SteveEntity steve) {
        steve.getSteveInventory().insert(new ItemStack(Items.BREAD, 16));
    }

    private static Need currentNeed(SteveEntity steve) {
        return NeedGoal.needOf(steve.getAutonomyController().getActiveGoal());
    }

    @SteveGameTest(structure = "steve:empty", padding = 48, maxTicks = 3_000)
    public static void emptyHandedSteveMakesHisOwnTools(GameTestHelper helper) {
        SteveEntity steve = spawnOnFloor(helper, -4, 16, -4, 4);
        growTree(helper, new BlockPos(12, 1, 0));
        giveFood(steve);
        steve.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        helper.succeedWhen(() -> {
            NeedReadings readings = NeedSensor.read(steve);
            helper.assertTrue(readings.pickaxe() > 0 && readings.weapon() > 0,
                "Steve must craft a pickaxe and a sword from the tree");
            helper.assertTrue(steve.getMemory().getGoalHistory().stream()
                .anyMatch(entry -> entry.contains("completed")), "The kit goal must be verified complete");
        });
    }

    @SteveGameTest(structure = "steve:empty", padding = 48, maxTicks = 20)
    public static void selfDirectedSteveNeverDigsAwayHisFooting(GameTestHelper helper) {
        SteveEntity steve = spawnOnFloor(helper, -2, 2, -2, 2);
        steve.getMemory().getNeeds().setHome(steve.blockPosition(), "minecraft:overworld");
        helper.setBlock(new BlockPos(0, -1, 0), Blocks.AIR);
        BlockPos footing = steve.blockPosition().below();
        helper.assertTrue(!NeedSensor.mayTake(steve, helper.getLevel(), footing), "There is a drop below");
        helper.assertTrue(NeedSensor.mayTake(steve, helper.getLevel(), footing.east()), "Other stone is fine");
        helper.succeed();
    }

    @SteveGameTest(structure = "steve:empty", padding = 48, maxTicks = 700)
    public static void selfDirectedSteveLeavesBuildingsAlone(GameTestHelper helper) {
        SteveEntity steve = spawnOnFloor(helper, -4, 8, -4, 4);
        BlockPos beam = new BlockPos(5, 1, 0);
        for (int y = 0; y < 3; y++) helper.setBlock(beam.above(y), Blocks.BIRCH_LOG);
        giveFood(steve);
        steve.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        helper.runAfterDelay(600, () -> {
            for (int y = 0; y < 3; y++) helper.assertBlockPresent(Blocks.BIRCH_LOG, beam.above(y));
            helper.succeed();
        });
    }

    @SteveGameTest(structure = "steve:empty", padding = 48, maxTicks = 1_200)
    public static void hungrySteveHuntsAndCollectsMeat(GameTestHelper helper) {
        SteveEntity steve = spawnOnFloor(helper, -4, 12, -4, 4);
        giveTools(steve);
        helper.spawn(EntityTypes.COW, new BlockPos(9, 1, 0));
        var pet = helper.spawn(EntityTypes.COW, new BlockPos(5, 1, 0));
        pet.setCustomName(Component.literal("Bessie"));
        steve.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        helper.succeedWhen(() -> {
            helper.assertTrue(steve.getSteveInventory().count(Items.BEEF) > 0, "Beef must be carried");
            helper.assertTrue(pet.isAlive(), "A named animal must be spared");
        });
    }

    @SteveGameTest(structure = "steve:empty", padding = 48, maxTicks = 1_500)
    public static void fullSteveStoresBulkInHisOwnChest(GameTestHelper helper) {
        SteveEntity steve = spawnOnFloor(helper, -4, 4, -4, 4);
        giveTools(steve);
        giveFood(steve);
        steve.getSteveInventory().insert(new ItemStack(Items.CHEST));
        while (steve.getSteveInventory().canInsert(new ItemStack(Items.GRAVEL, 64))) {
            steve.getSteveInventory().insert(new ItemStack(Items.GRAVEL, 64));
        }
        steve.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        helper.succeedWhen(() -> {
            BlockPos chest = steve.getMemory().getNeeds().getChest();
            helper.assertTrue(chest != null && helper.getLevel().getBlockState(chest).is(Blocks.CHEST),
                "Steve must place and remember his chest");
            helper.assertTrue(NeedScores.of(NeedSensor.read(steve)).get(Need.SPACE) >= 70,
                "Enough gravel must be stored");
            helper.assertTrue(steve.getSteveInventory().count(Items.IRON_PICKAXE)
                + (steve.getMainHandItem().is(Items.IRON_PICKAXE) ? 1 : 0) == 1, "Tools must be kept");
        });
    }

    @SteveGameTest(structure = "steve:empty", padding = 48, maxTicks = 900)
    public static void playerGoalsComeBeforeNeeds(GameTestHelper helper) {
        SteveEntity steve = spawnOnFloor(helper, -4, 16, -4, 4);
        growTree(helper, new BlockPos(12, 1, 0));
        giveFood(steve);
        steve.getSteveInventory().insert(new ItemStack(Items.OAK_LOG));
        steve.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        AgentGoal[] order = new AgentGoal[1];
        helper.onEachTick(() -> {
            if (order[0] == null && currentNeed(steve) == Need.KIT) {
                order[0] = steve.getAutonomyController().submitUserGoal("craft 4 oak_planks", null);
                helper.assertTrue(steve.getAutonomyController().getActiveGoal() == order[0],
                    "The order must replace the need at once");
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(order[0] != null && order[0].getStatus() == GoalStatus.COMPLETED,
                "The order must be completed");
            helper.assertTrue(currentNeed(steve) == Need.KIT, "Steve must return to his needs afterwards");
        });
    }

    @SteveGameTest(structure = "steve:empty", padding = 48, maxTicks = 900)
    public static void hopelessNeedIsPostponedNotRepeated(GameTestHelper helper) {
        SteveEntity steve = spawnOnFloor(helper, -2, 2, -2, 2);
        giveFood(steve);
        steve.getMemory().getNeeds().setHome(steve.blockPosition(), "minecraft:overworld");
        // Everything around is protected, so there is neither wood nor a chance to find some.
        PermissionManager.getInstance().setPermission(steve.getUUID(), ActionPermission.NONE);
        steve.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        helper.runAfterDelay(850, () -> {
            PermissionManager.getInstance().clearPermission(steve.getUUID());
            var attempts = steve.getMemory().getGoalHistory().stream()
                .filter(entry -> entry.contains("blocked")).toList();
            // The ladder has its own first goal, and that is postponed in the same way.
            helper.assertTrue(attempts.stream().filter(entry -> entry.contains("Get basic tools")).count() == 1
                && attempts.size() == attempts.stream().distinct().count(),
                "One attempt per retry period, not " + attempts);
            helper.assertTrue(steve.getMemory().getPersistedGoals().isEmpty(),
                "A failed need must not fill the list of player goals");
            helper.succeed();
        });
    }

    @SteveGameTest(structure = "steve:empty", padding = 48, maxTicks = 400)
    public static void goalDrivenSteveInventsNoGoals(GameTestHelper helper) {
        SteveEntity steve = spawnOnFloor(helper, -2, 2, -2, 2);
        helper.runAfterDelay(350, () -> {
            helper.assertTrue(steve.getAutonomyController().getActiveGoal() == null,
                "Needs are opt-in through PROACTIVE mode");
            helper.succeed();
        });
    }

    // ── Reflexes ────────────────────────────────────────────────────

    @SteveGameTest(structure = "steve:empty", padding = 48, maxTicks = 600)
    public static void healthySteveFightsBackAndResumesHisOrder(GameTestHelper helper) {
        SteveEntity steve = spawnOnFloor(helper, -4, 20, -4, 4);
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_SWORD));
        helper.setBlock(new BlockPos(6, 1, 0), Blocks.STRIPPED_DARK_OAK_LOG);
        var attacker = helper.spawn(EntityTypes.HUSK, new BlockPos(3, 1, 3));
        attacker.setTarget(steve);
        AgentGoal order = steve.getAutonomyController().submitUserGoal("gather 1 stripped_dark_oak_log", null);
        helper.succeedWhen(() -> {
            helper.assertTrue(!attacker.isAlive(), "The attacker must be defeated");
            helper.assertTrue(order.getStatus() == GoalStatus.COMPLETED, "The order must be finished afterwards");
        });
    }

    @SteveGameTest(structure = "steve:empty", padding = 48, maxTicks = 400)
    public static void weakSteveRunsAway(GameTestHelper helper) {
        SteveEntity steve = spawnOnFloor(helper, -24, 24, -24, 24);
        steve.setHealth(5);
        var attacker = helper.spawn(EntityTypes.HUSK, new BlockPos(4, 1, 0));
        attacker.setTarget(steve);
        helper.runAfterDelay(20, () -> helper.assertTrue(
            steve.getReflexes().current() == ReflexPolicy.Reflex.FLEE, "Steve must be fleeing"));
        helper.runAfterDelay(25, () -> helper.succeedWhen(() -> {
            helper.assertTrue(steve.distanceTo(attacker) > 12, "Steve must gain distance");
            helper.assertTrue(attacker.getHealth() == attacker.getMaxHealth(), "Steve must not fight");
        }));
    }

    @SteveGameTest(structure = "steve:empty", padding = 48, maxTicks = 300)
    public static void corneredSteveStrikesBack(GameTestHelper helper) {
        SteveEntity steve = spawnOnFloor(helper, -2, 2, -2, 2);
        steve.setHealth(6);
        var attacker = helper.spawn(EntityTypes.HUSK, new BlockPos(1, 1, 1));
        attacker.setTarget(steve);
        // Whether he wins at this health is luck; keep him alive to see what he decides.
        helper.onEachTick(() -> steve.setHealth(6));
        helper.succeedWhen(() -> helper.assertTrue(attacker.getHealth() < attacker.getMaxHealth(),
            "With nowhere to run, Steve must fight"));
    }

    @SteveGameTest(structure = "steve:empty", padding = 48, maxTicks = 200)
    public static void woundedSteveEatsWithoutBeingTold(GameTestHelper helper) {
        SteveEntity steve = spawnOnFloor(helper, -2, 2, -2, 2);
        steve.getSteveInventory().insert(new ItemStack(Items.BREAD, 3));
        steve.setHealth(12);
        helper.succeedWhen(() -> {
            helper.assertTrue(steve.getHealth() > 14, "Food must restore health");
            helper.assertTrue(steve.getSteveInventory().count(Items.BREAD) == 2, "Only the needed food is eaten");
        });
    }

    @SteveGameTest(structure = "steve:empty", padding = 48, maxTicks = 200)
    public static void bystandersDoNotDistractSteve(GameTestHelper helper) {
        SteveEntity steve = spawnOnFloor(helper, -4, 4, -4, 4);
        var bystander = helper.spawn(EntityTypes.HUSK, new BlockPos(3, 1, 0));
        helper.runAfterDelay(150, () -> {
            helper.assertTrue(bystander.isAlive() && steve.getReflexes().current() == ReflexPolicy.Reflex.NONE,
                "A mob that is not after Steve is ignored");
            helper.succeed();
        });
    }
}
