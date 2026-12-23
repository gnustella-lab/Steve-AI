package com.steve.ai.gametest;

import com.steve.ai.SteveMod;
import com.steve.ai.action.actions.GatherResourceAction;
import com.steve.ai.action.actions.BaseAction;
import com.steve.ai.action.Task;
import com.steve.ai.autonomy.AgentGoal;
import com.steve.ai.autonomy.AutonomyMode;
import com.steve.ai.autonomy.GoalStatus;
import com.steve.ai.entity.SteveEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.UUID;

/** A Steve who lives on his own: awake without players, back after death, and with something to work towards. */
@SteveGameTestNamespace("steve_life")
public final class LifeGameTests {
    static final int GROUND = 24;

    private LifeGameTests() {
    }

    static SteveEntity spawn(GameTestHelper helper, BlockPos position) {
        SteveEntity steve = new SteveEntity(SteveMod.STEVE_ENTITY.get(), helper.getLevel());
        steve.setSteveName("Life_" + UUID.randomUUID().toString().substring(0, 8));
        steve.setPos(Vec3.atBottomCenterOf(helper.absolutePos(position)));
        steve.getAutonomyController().setPlanner(context -> {
            throw new IllegalStateException("A self-directed Steve must not call the LLM");
        });
        helper.getLevel().addFreshEntity(steve);
        return steve;
    }

    /** A block of land: rock with iron, a layer of soil and air above, with a rim that nobody can leave. */
    static void raiseLand(GameTestHelper helper, int radius, int depth) {
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                boolean rim = Math.abs(x) == radius || Math.abs(z) == radius;
                for (int y = GROUND - depth; y <= GROUND + 6; y++) {
                    BlockState state;
                    if (rim || y == GROUND - depth) state = Blocks.BARRIER.defaultBlockState();
                    else if (y > GROUND) state = Blocks.AIR.defaultBlockState();
                    else if (y == GROUND) state = Blocks.GRASS_BLOCK.defaultBlockState();
                    else if (y > GROUND - 3) state = Blocks.DIRT.defaultBlockState();
                    else if (x % 4 == 0 && z % 4 == 0 && y % 3 == 0) state = Blocks.IRON_ORE.defaultBlockState();
                    else state = Blocks.STONE.defaultBlockState();
                    helper.setBlock(new BlockPos(x, y, z), state);
                }
            }
        }
        NightGameTests.setTime(helper, "1000");
    }

    private static int inTheWorld(GameTestHelper helper, Item item, BlockPos center) {
        return helper.getLevel().getEntitiesOfClass(ItemEntity.class,
                net.minecraft.world.phys.AABB.ofSize(Vec3.atCenterOf(center), 60, 60, 60),
                entity -> entity.isAlive() && entity.getItem().is(item)).stream()
            .mapToInt(entity -> entity.getItem().getCount()).sum();
    }

    private static int owned(SteveEntity steve, Item item) {
        int worn = 0;
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            if (steve.getItemBySlot(slot).is(item)) worn += steve.getItemBySlot(slot).getCount();
        }
        return worn + steve.getSteveInventory().count(item);
    }

    // ── Awake ───────────────────────────────────────────────────────

    @SteveGameTest(structure = "steve:empty", padding = 160, maxTicks = 700)
    public static void selfDirectedSteveKeepsHisSurroundingsAwake(GameTestHelper helper) {
        helper.setBlock(new BlockPos(0, 0, 0), Blocks.STONE);
        SteveEntity steve = spawn(helper, new BlockPos(0, 1, 0));
        steve.setNoGravity(true);
        BlockPos nearby = steve.blockPosition().offset(32, 0, 0);
        helper.assertTrue(!helper.getLevel().isPositionEntityTicking(nearby), "Nothing else may keep it awake");
        steve.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        helper.runAfterDelay(200, () -> {
            helper.assertTrue(helper.getLevel().isPositionEntityTicking(nearby), "Hunting range must tick");
            steve.getAutonomyController().stop();
        });
        helper.runAfterDelay(500, () -> {
            helper.assertTrue(!helper.getLevel().isPositionEntityTicking(nearby), "A stopped Steve releases it");
            helper.succeed();
        });
    }

    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 2_000)
    public static void blockedOrderIsTriedAgainOnceTheItemIsThere(GameTestHelper helper) {
        raiseLand(helper, 5, 4);
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND + 1, 0));
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_PICKAXE));
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_SWORD));
        steve.getSteveInventory().insert(new ItemStack(Items.BREAD, 16));
        steve.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        AgentGoal order = steve.getAutonomyController().submitUserGoal("craft 4 oak_planks", null);
        boolean[] supplied = new boolean[1];
        helper.succeedWhen(() -> {
            if (!supplied[0]) {
                helper.assertTrue(order.getStatus() == GoalStatus.BLOCKED, "Without wood the order must block");
                supplied[0] = true;
                steve.getSteveInventory().insert(new ItemStack(Items.OAK_LOG));
            }
            helper.assertTrue(steve.getMemory().getGoalHistory().stream()
                .anyMatch(entry -> entry.contains("craft 4 oak_planks") && entry.contains("completed")),
                "The order must be finished once wood is there");
            // Saving writes everything that is still queued, so it shows whether the old attempt is gone.
            steve.getAutonomyController().prepareForSave();
            helper.assertTrue(steve.getMemory().getPersistedGoals().stream()
                .noneMatch(goal -> goal.getDescription().equals("craft 4 oak_planks")),
                "A finished order must not come back");
        });
    }

    // ── A second life ───────────────────────────────────────────────

    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 3_000)
    public static void deadSteveComesBackAndFetchesHisThings(GameTestHelper helper) {
        raiseLand(helper, 14, 4);
        SteveEntity first = spawn(helper, new BlockPos(-10, GROUND + 1, 0));
        first.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        first.getSteveInventory().insert(new ItemStack(Items.GOLD_INGOT, 10));
        first.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
        first.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        first.syncEquipmentToInventory();
        BlockPos grave = helper.absolutePos(new BlockPos(9, GROUND + 1, 0));
        first.setPos(Vec3.atBottomCenterOf(grave));
        helper.runAfterDelay(5, () -> {
            first.hurtServer(helper.getLevel(), helper.getLevel().damageSources().genericKill(), 1_000);
            for (Item item : new Item[]{Items.GOLD_INGOT, Items.IRON_SWORD, Items.IRON_HELMET}) {
                int expected = item == Items.GOLD_INGOT ? 10 : 1;
                int dropped = inTheWorld(helper, item, grave);
                helper.assertTrue(dropped == expected, "Death must drop " + expected + " " + item + ", not " + dropped);
            }
        });
        helper.runAfterDelay(6, () -> helper.succeedWhen(() -> {
            SteveEntity second = SteveMod.getSteveManager().getSteve(first.getUUID());
            helper.assertTrue(second != null && second != first && second.isAlive(), "Steve must come back");
            helper.assertTrue(second.getSteveName().equals(first.getSteveName()), "It is the same Steve");
            for (Item item : new Item[]{Items.GOLD_INGOT, Items.IRON_SWORD, Items.IRON_HELMET}) {
                int expected = item == Items.GOLD_INGOT ? 10 : 1;
                helper.assertTrue(owned(second, item) == expected && inTheWorld(helper, item, grave) == 0,
                    "He must have exactly " + expected + " " + item);
            }
        }));
    }

    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 900)
    public static void steveOnOrdersStaysDead(GameTestHelper helper) {
        raiseLand(helper, 4, 4);
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND + 1, 0));
        helper.runAfterDelay(5, () ->
            steve.hurtServer(helper.getLevel(), helper.getLevel().damageSources().genericKill(), 1_000));
        helper.runAfterDelay(850, () -> {
            helper.assertTrue(SteveMod.getSteveManager().getSteve(steve.getUUID()) == null,
                "Only a PROACTIVE Steve comes back");
            helper.succeed();
        });
    }

    /** Both pickaxes are faster than bare hands, but iron ore only gives something to the better one. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 400)
    public static void steveTakesThePickaxeThatGetsTheOre(GameTestHelper helper) {
        raiseLand(helper, 4, 4);
        helper.setBlock(new BlockPos(2, GROUND + 1, 0), Blocks.IRON_ORE);
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND + 1, 0));
        steve.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.WOODEN_PICKAXE));
        steve.getSteveInventory().insert(new ItemStack(Items.STONE_PICKAXE));
        steve.syncEquipmentToInventory();
        BaseAction gather = new GatherResourceAction(steve,
            new Task("gather", Map.of("resource", "iron_ore", "quantity", 1)));
        gather.start();
        helper.onEachTick(gather::tick);
        helper.succeedWhen(() -> helper.assertTrue(owned(steve, Items.RAW_IRON) == 1, "He must get the raw iron"));
    }

    // ── The ladder ──────────────────────────────────────────────────

    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 24_000)
    public static void emptyHandedSteveClimbsToTheIronPickaxe(GameTestHelper helper) {
        raiseLand(helper, 20, 22);
        for (int x = -12; x <= 12; x += 8) {
            for (int z = -12; z <= 12; z += 8) NeedsGameTests.growTree(helper, new BlockPos(x, GROUND + 1, z));
        }
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND + 1, 0));
        steve.getSteveInventory().insert(new ItemStack(Items.BREAD, 32));
        steve.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        // The clock is shared, and this test is about progress rather than about nights.
        helper.onEachTick(() -> {
            if (helper.getTick() % 4_000 == 0) NightGameTests.setTime(helper, "1000");
        });
        helper.succeedWhen(() -> helper.assertTrue(owned(steve, Items.IRON_PICKAXE) > 0,
            "Steve must get to the iron pickaxe without a command; doing: "
                + steve.getAutonomyController().getStatusSummary()));
    }
}
