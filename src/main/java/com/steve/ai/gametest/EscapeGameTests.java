package com.steve.ai.gametest;

import static com.steve.ai.gametest.LifeGameTests.GROUND;
import static com.steve.ai.gametest.LifeGameTests.raiseLand;
import static com.steve.ai.gametest.LifeGameTests.spawn;

import com.steve.ai.SteveMod;
import com.steve.ai.action.Task;
import com.steve.ai.action.actions.BaseAction;
import com.steve.ai.action.actions.ProspectAction;
import com.steve.ai.action.actions.ShelterAction;
import com.steve.ai.action.actions.SurfaceAction;
import com.steve.ai.autonomy.AutonomyMode;
import com.steve.ai.autonomy.needs.Need;
import com.steve.ai.autonomy.needs.NeedPlanner;
import com.steve.ai.autonomy.needs.NeedSensor;
import com.steve.ai.entity.SteveEntity;
import com.steve.ai.event.ServerEventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Path;

import java.util.Map;

/** Places a Steve who digs, swims and climbs on his own gets into, and has to get out of again. */
@SteveGameTestNamespace("steve_escape")
public final class EscapeGameTests {
    private EscapeGameTests() {
    }

    @SteveGameTest(structure = "steve:empty", padding = 160, maxTicks = 400)
    public static void steveNeverWalksOutOfTheLoadedWorld(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos start = helper.absolutePos(new BlockPos(0, 30, 0));
        SteveEntity steve = spawn(helper, new BlockPos(0, 30, 0));
        steve.setNoGravity(true);
        helper.onEachTick(() -> {
            // Nothing keeps the chunks loaded for a Steve on orders, and he is pushed out of them.
            if (steve.getX() < start.getX() + 300) steve.setDeltaMovement(1.0, 0, 0);
            helper.assertTrue(level.hasChunkAt(steve.blockPosition()), "Steve left the loaded world");
        });
        helper.runAfterDelay(350, () -> {
            helper.assertTrue(steve.getX() > start.getX() + 16, "He must have moved for this to prove anything, not "
                + (steve.getX() - start.getX()) + ", known: "
                + (SteveMod.getSteveManager().getSteve(steve.getUUID()) == steve));
            helper.assertTrue(SteveMod.getSteveManager().getSteve(steve.getUUID()) == steve, "He must stay known");
            helper.succeed();
        });
    }

    @SteveGameTest(structure = "steve:empty", padding = 32, maxTicks = 100)
    public static void steveIsKnownAgainWhenHisChunkComesBack(GameTestHelper helper) {
        helper.setBlock(new BlockPos(0, 0, 0), Blocks.STONE);
        SteveEntity steve = spawn(helper, new BlockPos(0, 1, 0));
        helper.runAfterDelay(5, () -> ServerEventHandler.onEntityLeave(helper.getLevel(), steve));
        helper.runAfterDelay(20, () -> {
            helper.assertTrue(SteveMod.getSteveManager().getSteve(steve.getUUID()) == steve,
                "A living Steve must be listed");
            helper.succeed();
        });
    }

    /** Under the lake he can only go sideways, and only the island in its middle leads up. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 12_000)
    public static void steveFindsHisWayUpFromUnderALake(GameTestHelper helper) {
        raiseLand(helper, 8, 14);
        for (int x = -7; x <= 7; x++) {
            for (int z = -7; z <= 7; z++) {
                boolean island = Math.abs(x) <= 3 && Math.abs(z) <= 3;
                for (int y = GROUND - 6; y <= GROUND; y++) {
                    if (!island) helper.setBlock(new BlockPos(x, y, z), Blocks.WATER);
                }
            }
        }
        BlockPos cave = new BlockPos(-6, GROUND - 12, -6);
        helper.setBlock(cave, Blocks.AIR);
        helper.setBlock(cave.above(), Blocks.AIR);
        SteveEntity steve = spawn(helper, cave);
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_PICKAXE));
        steve.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_PICKAXE));
        BaseAction climb = new SurfaceAction(steve, new Task("surface", Map.of()));
        climb.start();
        helper.onEachTick(climb::tick);
        helper.succeedWhen(() -> helper.assertTrue(steve.blockPosition().getY()
                >= helper.absolutePos(new BlockPos(0, GROUND - 2, 0)).getY(),
            "Steve must find the way up; he is at " + helper.relativePos(steve.blockPosition()).toShortString()
                + ", " + climb.getDescription() + (climb.isComplete() ? ": " + climb.getResult().getMessage() : "")));
    }

    /** A narrow trench on uneven ground: open to the sky, but no way to walk out. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 1_000)
    public static void steveDigsHisWayOutOfATrench(GameTestHelper helper) {
        raiseLand(helper, 9, 6);
        for (int z = -2; z <= 2; z++) {
            for (int y = GROUND - 1; y <= GROUND; y++) helper.setBlock(new BlockPos(0, y, z), Blocks.AIR);
        }
        // Lower ground on one side, as on a slope.
        for (int z = -8; z <= 8; z++) {
            for (int y = GROUND - 2; y <= GROUND; y++) helper.setBlock(new BlockPos(4, y, z), Blocks.AIR);
        }
        BlockPos bottom = new BlockPos(0, GROUND - 1, 0);
        SteveEntity steve = spawn(helper, bottom);
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_PICKAXE));
        BaseAction climb = new SurfaceAction(steve, new Task("surface", Map.of()));
        helper.onEachTick(() -> {
            if (helper.getTick() == 20) {
                helper.assertTrue(NeedSensor.isUnderground(steve), "Nobody can walk out of this trench");
                climb.start();
            }
            if (helper.getTick() > 20) climb.tick();
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(climb.isComplete() && climb.getResult().isSuccess(), "He must get out");
            helper.assertTrue(!NeedSensor.isUnderground(steve), "He must be able to walk away");
        });
    }

    /** Room to walk around, but a cliff on every side: a ledge above the sea looks just like this. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 3_000)
    public static void steveDigsHisWayOffALedge(GameTestHelper helper) {
        raiseLand(helper, 12, 8);
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 2; z++) {
                for (int y = GROUND - 4; y <= GROUND; y++) helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
            }
        }
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND - 4, 0));
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_PICKAXE));
        BaseAction climb = new SurfaceAction(steve, new Task("surface", Map.of()));
        helper.onEachTick(() -> {
            if (helper.getTick() == 20) {
                helper.assertTrue(NeedSensor.isUnderground(steve), "Nobody can walk away from this ledge");
                climb.start();
            }
            if (helper.getTick() > 20) climb.tick();
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(climb.isComplete(), "Still digging: " + climb.getDescription());
            helper.assertTrue(climb.getResult().isSuccess(), climb.getResult().getMessage());
            helper.assertTrue(helper.relativePos(steve.blockPosition()).getY() >= GROUND, "He must be up there");
        });
    }

    /** Between the points of a dripstone cave there is no other block that he could remove. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 3_000)
    public static void steveGetsOutFromBetweenDripstone(GameTestHelper helper) {
        raiseLand(helper, 9, 12);
        for (int y = GROUND - 9; y <= GROUND - 6; y++) {
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    boolean free = x == 0 && z == 0 && y > GROUND - 9;
                    helper.setBlock(new BlockPos(x, y, z), free ? Blocks.AIR : Blocks.POINTED_DRIPSTONE);
                }
            }
        }
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND - 8, 0));
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_PICKAXE));
        expectWayOut(helper, steve);
    }

    /** Sand comes down and brings water into the step he has begun; there are other ways up. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 3_000)
    public static void steveTriesAnotherWayWhenAStepFails(GameTestHelper helper) {
        raiseLand(helper, 9, 12);
        BlockPos cave = new BlockPos(0, GROUND - 9, 0);
        helper.setBlock(cave, Blocks.AIR);
        helper.setBlock(cave.above(), Blocks.AIR);
        BlockPos water = cave.east().above(4);
        helper.setBlock(water, Blocks.WATER);
        helper.setBlock(water.below(2), Blocks.SAND);
        helper.setBlock(water.below(), Blocks.SAND);
        SteveEntity steve = spawn(helper, cave);
        steve.setYRot(-90);
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_PICKAXE));
        expectWayOut(helper, steve);
    }

    /** Leaves carry him but are no ground to build a stair on, and the last ones hang above the meadow. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 2_000)
    public static void steveGetsDownFromATreetop(GameTestHelper helper) {
        raiseLand(helper, 9, 6);
        var leaves = Blocks.OAK_LEAVES.defaultBlockState()
            .setValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT, true);
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                for (int y = GROUND + 4; y <= GROUND + 6; y++) helper.setBlock(new BlockPos(x, y, z), leaves);
            }
        }
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND + 7, 0));
        BaseAction climb = new SurfaceAction(steve, new Task("surface", Map.of()));
        climb.start();
        helper.onEachTick(climb::tick);
        helper.succeedWhen(() -> {
            helper.assertTrue(climb.isComplete(), "Still digging: " + climb.getDescription());
            helper.assertTrue(climb.getResult().isSuccess(), climb.getResult().getMessage());
            helper.assertTrue(helper.relativePos(steve.blockPosition()).getY() <= GROUND + 1, "He must be on the ground");
            helper.assertTrue(steve.getHealth() >= steve.getMaxHealth() - 3, "Health is " + steve.getHealth());
        });
    }

    /** The place looks open, yet no path leads out of the thorns. Only his failures can tell him so. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 6_000)
    public static void steveLeavesAPlaceWhereEveryWalkFails(GameTestHelper helper) {
        raiseLand(helper, 16, 4);
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                if (Math.max(Math.abs(x), Math.abs(z)) < 2) continue;
                helper.setBlock(new BlockPos(x, GROUND + 1, z), Blocks.SWEET_BERRY_BUSH);
            }
        }
        NeedsGameTests.growTree(helper, new BlockPos(-11, GROUND + 1, 0));
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND + 1, 0));
        steve.getSteveInventory().insert(new ItemStack(Items.BREAD, 16));
        steve.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        helper.succeedWhen(() -> helper.assertTrue(steve.getSteveInventory().getContents().stream()
            .anyMatch(stack -> stack.is(net.minecraft.tags.ItemTags.LOGS)
                || stack.is(net.minecraft.tags.ItemTags.PLANKS)), "He must get to the tree"));
    }

    /** The pit is as close to home as he can walk, so without a memory he would drop into it forever. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 4_000)
    public static void steveDoesNotWalkIntoTheSameDeadEndAgain(GameTestHelper helper) {
        raiseLand(helper, 16, 8);
        for (int z = -1; z <= 1; z++) {
            for (int y = GROUND - 2; y <= GROUND; y++) helper.setBlock(new BlockPos(15, y, z), Blocks.AIR);
        }
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND + 1, 0));
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_PICKAXE));
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_SWORD));
        steve.getSteveInventory().insert(new ItemStack(Items.BREAD, 16));
        int slots = steve.getSteveInventory().getSlotCount();
        for (int slot = 0; slot < slots - 6; slot++) steve.getSteveInventory().insert(new ItemStack(Items.GRAVEL, 64));
        steve.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        steve.getMemory().getNeeds().setHome(helper.absolutePos(new BlockPos(60, GROUND + 1, 0)),
            helper.getLevel().dimension().identifier().toString());
        int[] falls = {0};
        boolean[] below = {false};
        helper.onEachTick(() -> {
            int y = helper.relativePos(steve.blockPosition()).getY();
            if (y <= GROUND - 2 && !below[0]) {
                falls[0]++;
                below[0] = true;
            } else if (y > GROUND) {
                below[0] = false;
            }
            helper.assertTrue(falls[0] <= 2, "He keeps walking into the same pit");
            if (helper.getTick() == 3_500) {
                helper.assertTrue(falls[0] > 0, "The pit was meant to be on his way");
                helper.succeed();
            }
        });
    }

    /** The rest of an old stair hangs in the air. A fall that hurts is better than staying up there for good. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 1_000)
    public static void steveJumpsDownFromAFloatingBlockWhenHeIsHealthy(GameTestHelper helper) {
        raiseLand(helper, 9, 6);
        helper.setBlock(new BlockPos(-4, GROUND + 9, 0), Blocks.DIRT);
        helper.setBlock(new BlockPos(4, GROUND + 9, 0), Blocks.DIRT);
        SteveEntity healthy = spawn(helper, new BlockPos(-4, GROUND + 10, 0));
        SteveEntity hurt = spawn(helper, new BlockPos(4, GROUND + 10, 0));
        hurt.setHealth(12);
        BaseAction jump = new SurfaceAction(healthy, new Task("surface", Map.of()));
        BaseAction stay = new SurfaceAction(hurt, new Task("surface", Map.of()));
        jump.start();
        stay.start();
        helper.onEachTick(() -> {
            jump.tick();
            stay.tick();
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(jump.isComplete() && jump.getResult().isSuccess(), "He must get down");
            helper.assertTrue(helper.relativePos(healthy.blockPosition()).getY() <= GROUND + 1, "He must be on the ground");
            helper.assertTrue(healthy.getHealth() >= 10, "Health is " + healthy.getHealth());
            helper.assertTrue(helper.relativePos(hurt.blockPosition()).getY() == GROUND + 10, "With 12 health he must stay");
        });
    }

    /**
     * In chunks that are loaded but not ticking the mod moves him itself. His age has to go on there: with
     * it standing still, every other Steve never starts to swim and drowns.
     */
    @SteveGameTest(structure = "steve:empty", padding = 128, maxTicks = 400)
    public static void steveFloatsWhereNothingElseTicks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pool = new BlockPos(64, GROUND, 0);
        keepLoaded(helper, pool, 2);
        for (int x = -4; x <= 4; x++) {
            for (int z = -2; z <= 2; z++) {
                for (int y = -1; y <= 5; y++) {
                    boolean wall = Math.abs(x) == 4 || Math.abs(z) == 2 || y == -1;
                    helper.setBlock(pool.offset(x, y, z), wall ? Blocks.BARRIER : y < 5 ? Blocks.WATER : Blocks.AIR);
                }
            }
        }
        SteveEntity one = spawn(helper, pool.west(2));
        SteveEntity other = spawn(helper, pool.east(2));
        helper.assertTrue((one.getId() + other.getId()) % 2 != 0, "Both kinds of ids are needed");
        // Both have lived elsewhere before; newborn mobs are treated differently.
        one.tickCount = 100;
        other.tickCount = 100;
        helper.onEachTick(() -> keepLoaded(helper, pool, 2));
        helper.runAfterDelay(200, () -> {
            helper.assertTrue(!level.isPositionEntityTicking(one.blockPosition()), "Nothing else may tick here");
            for (SteveEntity steve : java.util.List.of(one, other)) {
                helper.assertTrue(!steve.isEyeInFluid(net.minecraft.tags.FluidTags.WATER),
                    "Steve " + steve.getId() + " must float, not stand at " + helper.relativePos(steve.blockPosition()).toShortString());
            }
            helper.succeed();
        });
    }

    /** Wherever he looks there is water, so no direction seems worth it; he has to swim on all the same. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 6_000)
    public static void steveSwimsOutOfAWideLake(GameTestHelper helper) {
        int shore = 27;
        raiseLand(helper, 30, 4);
        for (int x = -shore; x <= shore; x++) {
            for (int z = -shore; z <= shore; z++) {
                for (int y = GROUND - 2; y <= GROUND; y++) helper.setBlock(new BlockPos(x, y, z), Blocks.WATER);
            }
        }
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND, 0));
        steve.getSteveInventory().insert(new ItemStack(Items.BREAD, 16));
        steve.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        // Only four Steves at a time keep their own surroundings loaded, and other tests may have taken the places.
        helper.onEachTick(() -> keepLoaded(helper, BlockPos.ZERO, 4));
        helper.succeedWhen(() -> {
            BlockPos here = helper.relativePos(steve.blockPosition());
            helper.assertTrue(Math.max(Math.abs(here.getX()), Math.abs(here.getZ())) > shore && !steve.isInWater(),
                "He must get ashore, not stay at " + here.toShortString());
        });
    }

    /** A wide cave at the other end of his stair is not the open country, however much room there is. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 3_000)
    public static void steveIsStillUndergroundAtTheEndOfAStairFromACave(GameTestHelper helper) {
        raiseLand(helper, 12, 14);
        for (int x = -11; x <= 0; x++) {
            for (int z = -8; z <= 8; z++) {
                for (int y = GROUND - 9; y <= GROUND - 5; y++) helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
            }
        }
        for (int x = 1; x <= 7; x++) {
            for (int y = 0; y < (x == 7 ? 2 : 3); y++) helper.setBlock(new BlockPos(x, GROUND - 9 + x + y, 0), Blocks.AIR);
        }
        SteveEntity steve = spawn(helper, new BlockPos(7, GROUND - 2, 0));
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_PICKAXE));
        helper.assertTrue(NeedSensor.isUnderground(steve), "There is no way to the surface from here");
        expectWayOut(helper, steve);
    }

    /** When every place he could walk to is a dead end, walking will not help him. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 100)
    public static void steveIsCutOffWhenOnlyDeadEndsAreLeft(GameTestHelper helper) {
        raiseLand(helper, 16, 2);
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND + 1, 0));
        steve.getMemory().getNeeds().setHome(steve.blockPosition(), "minecraft:overworld");
        helper.runAfterDelay(20, () -> {
            helper.assertTrue(!NeedSensor.isCutOff(steve), "The meadow is open");
            for (int i = 0; i < 30; i++) {
                BlockPos target = NeedSensor.look(steve, Need.FOOD, 0).exploreTarget();
                if (target == null) {
                    helper.assertTrue(i > 0, "There must be somewhere to go at first");
                    helper.assertTrue(NeedSensor.isCutOff(steve), "Nowhere to go must mean cut off");
                    helper.succeed();
                    return;
                }
                steve.getMemory().getNeeds().addDeadEnd(target);
            }
            helper.fail("Dead ends must not be proposed again");
        });
    }

    /** He stands on the edge of the last leaf, so the block under the middle of his feet is air. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 1_000)
    public static void steveGetsDownFromTheEdgeOfALeaf(GameTestHelper helper) {
        raiseLand(helper, 9, 6);
        helper.setBlock(new BlockPos(0, GROUND + 6, 0), Blocks.OAK_LEAVES.defaultBlockState()
            .setValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT, true));
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND + 7, 0));
        steve.setPos(steve.getX() + 0.7, steve.getY(), steve.getZ());
        BaseAction climb = new SurfaceAction(steve, new Task("surface", Map.of()));
        helper.runAfterDelay(20, climb::start);
        helper.onEachTick(() -> {
            if (helper.getTick() > 20) climb.tick();
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(climb.isComplete(), "Still up there: " + climb.getDescription());
            helper.assertTrue(climb.getResult().isSuccess(), climb.getResult().getMessage());
            helper.assertTrue(helper.relativePos(steve.blockPosition()).getY() <= GROUND + 1, "He must be on the ground");
        });
    }

    /** Evening comes while he is still falling; the walls belong around the place where he lands. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 600)
    public static void steveBuildsHisShelterWhereHeLands(GameTestHelper helper) {
        raiseLand(helper, 9, 6);
        helper.setBlock(new BlockPos(3, GROUND + 1, 0), Blocks.CHEST);
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND + 3, 0));
        // The controller would take down walls that no action of its own is building.
        steve.getAutonomyController().setMode(AutonomyMode.OFF);
        steve.getSteveInventory().insert(new ItemStack(Items.COBBLESTONE, 32));
        BaseAction shelter = new ShelterAction(steve, new Task("shelter", Map.of()));
        shelter.start();
        boolean[] closed = {false};
        helper.onEachTick(() -> {
            if (!shelter.isComplete()) shelter.tick();
            closed[0] |= com.steve.ai.autonomy.needs.Shelter.isInside(steve);
            helper.assertTrue(!steve.isInWall(), "He must not wall in his own head");
            for (BlockPos body : java.util.List.of(steve.feetPosition(), steve.feetPosition().above())) {
                helper.assertTrue(helper.getLevel().getBlockState(body).isAir(), "Nothing may be built inside himself");
            }
            if (helper.getTick() == 300) {
                helper.assertTrue(closed[0], "The walls must have been closed around him");
                helper.assertTrue(steve.getHealth() == steve.getMaxHealth(), "Health is " + steve.getHealth());
                helper.succeed();
            }
        });
    }

    /** Close to a corner the block beside his head suffocates him as well. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 200)
    public static void steveFreesTheSideOfHisHead(GameTestHelper helper) {
        raiseLand(helper, 5, 4);
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND + 1, 0));
        steve.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        steve.setPos(steve.getX() - 0.3, steve.getY(), steve.getZ() - 0.3);
        for (BlockPos beside : java.util.List.of(new BlockPos(-1, GROUND + 2, 0), new BlockPos(0, GROUND + 2, -1),
                new BlockPos(-1, GROUND + 2, -1))) {
            helper.setBlock(beside, Blocks.DIRT);
        }
        helper.assertTrue(steve.isInWall(), "The scene must suffocate him");
        helper.runAfterDelay(8, () -> {
            helper.assertTrue(!steve.isInWall(), "Nothing may be left in his head");
            helper.assertTrue(helper.getLevel().getBlockState(helper.absolutePos(new BlockPos(-1, GROUND + 2, 0))).isAir(),
                "He must dig it away, not just drift out of it");
            helper.succeed();
        });
    }

    /** What is stuck in his head has to go even where others have built. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 200)
    public static void steveFreesHisHeadNextToABuild(GameTestHelper helper) {
        raiseLand(helper, 6, 4);
        for (int x : new int[]{-3, 3}) helper.setBlock(new BlockPos(x, GROUND + 1, 1), Blocks.CHEST);
        SteveEntity sand = spawn(helper, new BlockPos(-3, GROUND + 1, 0));
        SteveEntity wall = spawn(helper, new BlockPos(3, GROUND + 1, 0));
        for (SteveEntity steve : java.util.List.of(sand, wall)) {
            steve.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        }
        helper.setBlock(new BlockPos(-3, GROUND + 2, 0), Blocks.DIRT);
        BlockPos head = new BlockPos(3, GROUND + 2, 0);
        helper.setBlock(head, Blocks.COBBLESTONE);
        wall.getMemory().getNeeds().addShelterBlock(helper.absolutePos(head));
        helper.runAfterDelay(100, () -> {
            helper.assertTrue(sand.getHealth() > sand.getMaxHealth() - 6, "Dirt: health is " + sand.getHealth());
            helper.assertTrue(wall.getHealth() > wall.getMaxHealth() - 6, "Own wall: health is " + wall.getHealth());
            helper.succeed();
        });
    }

    /** On his own stair in the middle of a huge cave, with nothing left to build on. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 6_000)
    public static void steveReusesHisStepsInAHugeCave(GameTestHelper helper) {
        hollowOut(helper);
        for (int step = 0; step < 4; step++) {
            helper.setBlock(new BlockPos(0, GROUND - 12 + step, step - 2), Blocks.DIRT);
        }
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND - 11, -2));
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_PICKAXE));
        expectWayOut(helper, steve);
    }

    /** From a tunnel that opens into the cave there is no reason to build out into the air. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 6_000)
    public static void steveStaysInTheRockRatherThanBridgingACave(GameTestHelper helper) {
        hollowOut(helper);
        BlockPos niche = new BlockPos(0, GROUND - 11, 9);
        helper.setBlock(niche, Blocks.AIR);
        helper.setBlock(niche.above(), Blocks.AIR);
        SteveEntity steve = spawn(helper, niche);
        steve.setYRot(180);
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_PICKAXE));
        steve.getSteveInventory().insert(new ItemStack(Items.DIRT, 5));
        expectWayOut(helper, steve);
        helper.onEachTick(() -> helper.assertTrue(steve.getSteveInventory().count(Items.DIRT) >= 5,
            "Nothing to build here"));
    }

    /** Loads the chunks around a place for this tick, without making them tick. */
    private static void keepLoaded(GameTestHelper helper, BlockPos place, int chunks) {
        ChunkPos center = ChunkPos.containing(helper.absolutePos(place));
        for (int x = -chunks; x <= chunks; x++) {
            for (int z = -chunks; z <= chunks; z++) helper.getLevel().getChunk(center.x() + x, center.z() + z);
        }
    }

    private static void hollowOut(GameTestHelper helper) {
        raiseLand(helper, 12, 18);
        for (int x = -8; x <= 8; x++) {
            for (int z = -8; z <= 8; z++) {
                for (int y = GROUND - 16; y <= GROUND - 5; y++) helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
            }
        }
    }

    private static void expectWayOut(GameTestHelper helper, SteveEntity steve) {
        BaseAction climb = new SurfaceAction(steve, new Task("surface", Map.of()));
        climb.start();
        helper.onEachTick(climb::tick);
        helper.succeedWhen(() -> {
            helper.assertTrue(climb.isComplete(), "Still digging: " + climb.getDescription() + " at "
                + helper.relativePos(steve.blockPosition()).toShortString());
            helper.assertTrue(climb.getResult().isSuccess(), climb.getResult().getMessage());
        });
    }

    /** A chest that somebody else put there marks a build, but his own must not lock him in. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 3_000)
    public static void steveIsNotLockedInByHisOwnChest(GameTestHelper helper) {
        raiseLand(helper, 9, 10);
        BlockPos cave = new BlockPos(0, GROUND - 7, 0);
        BlockPos chest = cave.south();
        helper.setBlock(cave, Blocks.AIR);
        helper.setBlock(cave.above(), Blocks.AIR);
        helper.setBlock(chest, Blocks.CHEST);
        SteveEntity steve = spawn(helper, cave);
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_PICKAXE));
        steve.getMemory().getNeeds().setHome(helper.absolutePos(cave),
            helper.getLevel().dimension().identifier().toString());
        BlockPos wall = helper.absolutePos(cave.north());
        helper.assertTrue(!NeedSensor.mayTake(steve, helper.getLevel(), wall), "Somebody lives here");
        steve.getMemory().getNeeds().setChest(helper.absolutePos(chest));
        helper.assertTrue(NeedSensor.mayTake(steve, helper.getLevel(), wall), "It is his own chest");
        helper.assertTrue(!NeedSensor.mayTake(steve, helper.getLevel(), helper.absolutePos(chest)),
            "The chest itself stays");
        BaseAction climb = new SurfaceAction(steve, new Task("surface", Map.of()));
        climb.start();
        helper.onEachTick(climb::tick);
        helper.succeedWhen(() -> {
            helper.assertTrue(climb.isComplete(), "Still digging: " + climb.getDescription());
            helper.assertTrue(climb.getResult().isSuccess(), climb.getResult().getMessage());
            helper.assertBlockPresent(Blocks.CHEST, chest);
        });
    }

    /** When the last pickaxe breaks down there, bare hands have to do. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 6_000)
    public static void steveGetsOutOfTheRockWithBareHands(GameTestHelper helper) {
        raiseLand(helper, 9, 10);
        BlockPos cave = new BlockPos(0, GROUND - 6, 0);
        helper.setBlock(cave, Blocks.AIR);
        helper.setBlock(cave.above(), Blocks.AIR);
        SteveEntity steve = spawn(helper, cave);
        BaseAction climb = new SurfaceAction(steve, new Task("surface", Map.of()));
        climb.start();
        helper.onEachTick(climb::tick);
        helper.succeedWhen(() -> {
            helper.assertTrue(climb.isComplete(), "Still digging: " + climb.getDescription());
            helper.assertTrue(climb.getResult().isSuccess(), climb.getResult().getMessage());
            helper.assertTrue(steve.getSteveInventory().count(Items.COBBLESTONE) == 0, "Bare hands get no stone");
        });
    }

    /** On a pillar the way out leads down, not over a bridge into the sky. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 1_500)
    public static void steveGetsDownFromAPillar(GameTestHelper helper) {
        raiseLand(helper, 8, 4);
        for (int y = GROUND + 1; y <= GROUND + 5; y++) helper.setBlock(new BlockPos(0, y, 0), Blocks.STONE);
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND + 6, 0));
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_PICKAXE));
        steve.getSteveInventory().insert(new ItemStack(Items.DIRT, 64));
        BaseAction climb = new SurfaceAction(steve, new Task("surface", Map.of()));
        helper.onEachTick(() -> {
            if (helper.getTick() == 10) climb.start();
            if (helper.getTick() > 10) climb.tick();
            helper.assertTrue(helper.relativePos(steve.blockPosition()).getY() <= GROUND + 6, "He must not build upwards");
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(climb.isComplete(), "Still digging: " + climb.getDescription());
            helper.assertTrue(climb.getResult().isSuccess(), climb.getResult().getMessage());
            helper.assertTrue(steve.getSteveInventory().count(Items.DIRT) == 64, "Nothing to build here");
        });
    }

    /** Mud is a little lower than a full block, so Steve's position is inside the block he stands on. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 1_500)
    public static void steveDigsHisWayOutOfMud(GameTestHelper helper) {
        raiseLand(helper, 9, 6);
        for (int x = -8; x <= 8; x++) {
            for (int z = -8; z <= 8; z++) {
                for (int y = GROUND - 5; y <= GROUND; y++) helper.setBlock(new BlockPos(x, y, z), Blocks.MUD);
            }
        }
        for (int y = GROUND - 3; y <= GROUND; y++) helper.setBlock(new BlockPos(0, y, 0), Blocks.AIR);
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND - 3, 0));
        BaseAction climb = new SurfaceAction(steve, new Task("surface", Map.of()));
        helper.onEachTick(() -> {
            if (helper.getTick() == 20) climb.start();
            if (helper.getTick() > 20) climb.tick();
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(climb.isComplete(), "Still digging: " + climb.getDescription());
            helper.assertTrue(climb.getResult().isSuccess(), climb.getResult().getMessage());
            helper.assertTrue(helper.relativePos(steve.blockPosition()).getY() >= GROUND - 1, "He must be up");
        });
    }

    /** Far from home he takes nothing, but he must still be able to get out of a hole. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 1_500)
    public static void steveGetsOutOfAHoleFarFromHome(GameTestHelper helper) {
        raiseLand(helper, 9, 8);
        for (int y = GROUND - 4; y <= GROUND; y++) helper.setBlock(new BlockPos(0, y, 0), Blocks.AIR);
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND - 4, 0));
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_PICKAXE));
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_SWORD));
        steve.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        steve.getMemory().getNeeds().setHome(steve.blockPosition().offset(500, 0, 0), "minecraft:overworld");
        helper.succeedWhen(() -> helper.assertTrue(
            helper.relativePos(steve.blockPosition()).getY() >= GROUND, "He must get out"));
    }

    /** A pond in a cave of the badlands: wet, dark and nothing but terracotta around. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 3_000)
    public static void steveGetsOutOfAPondInACave(GameTestHelper helper) {
        raiseLand(helper, 10, 12);
        for (int x = -9; x <= 9; x++) {
            for (int z = -9; z <= 9; z++) {
                for (int y = GROUND - 11; y <= GROUND; y++) {
                    boolean cave = Math.abs(x) <= 2 && Math.abs(z) <= 2 && y >= GROUND - 9 && y <= GROUND - 6;
                    helper.setBlock(new BlockPos(x, y, z), !cave ? Blocks.TERRACOTTA
                        : y <= GROUND - 8 ? Blocks.WATER : Blocks.AIR);
                }
            }
        }
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND - 8, 0));
        steve.getSteveInventory().insert(new ItemStack(Items.IRON_PICKAXE));
        BaseAction climb = new SurfaceAction(steve, new Task("surface", Map.of()));
        helper.onEachTick(() -> {
            if (helper.getTick() == 20) climb.start();
            if (helper.getTick() > 20) climb.tick();
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(climb.isComplete(), "Still digging: " + climb.getDescription());
            helper.assertTrue(climb.getResult().isSuccess(), climb.getResult().getMessage());
            helper.assertTrue(helper.relativePos(steve.blockPosition()).getY() >= GROUND - 3, "He must be up");
        });
    }

    /** East, where he wants to go first, there is a cliff. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 100)
    public static void steveExploresOnlyWhereHeCanWalk(GameTestHelper helper) {
        raiseLand(helper, 30, 2);
        for (int x = 15; x < 30; x++) {
            for (int z = -29; z <= 29; z++) {
                for (int y = GROUND + 1; y <= GROUND + 6; y++) helper.setBlock(new BlockPos(x, y, z), Blocks.STONE);
            }
        }
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND + 1, 0));
        steve.getMemory().getNeeds().setHome(steve.blockPosition(), "minecraft:overworld");
        helper.runAfterDelay(20, () -> {
            for (int heading = 0; heading < 8; heading++) {
                BlockPos target = NeedSensor.look(steve, Need.FOOD, heading).exploreTarget();
                helper.assertTrue(target != null, "There is a lot of open land");
                Path path = steve.getNavigation().createPath(target, 1);
                helper.assertTrue(path != null && path.canReach(), "Heading " + heading + " leads to "
                    + helper.relativePos(target).toShortString() + ", where he cannot go");
            }
            helper.succeed();
        });
    }

    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 200)
    public static void steveFreesHisHeadBeforeHeSuffocates(GameTestHelper helper) {
        raiseLand(helper, 5, 4);
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND + 1, 0));
        steve.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        helper.setBlock(new BlockPos(0, GROUND + 2, 0), Blocks.TERRACOTTA);
        helper.runAfterDelay(100, () -> {
            helper.assertTrue(steve.getHealth() > steve.getMaxHealth() - 6,
                "He must not suffocate; health is " + steve.getHealth());
            helper.succeed();
        });
    }

    /** Walls around him would keep him under water. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 400)
    public static void steveDoesNotWallHimselfInUnderWater(GameTestHelper helper) {
        raiseLand(helper, 12, 6);
        for (int x = -5; x <= 5; x++) {
            for (int z = -5; z <= 5; z++) {
                for (int y = GROUND - 2; y <= GROUND; y++) helper.setBlock(new BlockPos(x, y, z), Blocks.WATER);
            }
        }
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND - 1, 0));
        steve.getSteveInventory().insert(new ItemStack(Items.DIRT, 12));
        steve.getMemory().getNeeds().setHome(helper.absolutePos(new BlockPos(0, GROUND + 1, 0)),
            helper.getLevel().dimension().identifier().toString());
        BaseAction shelter = new ShelterAction(steve, new Task("shelter", Map.of()));
        helper.onEachTick(() -> {
            if (helper.getTick() == 40) {
                Task first = new NeedPlanner().next(Need.SHELTER, NeedSensor.look(steve, Need.SHELTER, 0)).get(0);
                helper.assertTrue("pathfind".equals(first.getAction()), "He must go ashore first, not " + first.getAction());
                BlockPos goal = new BlockPos(first.getIntParameter("x", 0), first.getIntParameter("y", 0),
                    first.getIntParameter("z", 0));
                helper.assertTrue(helper.getLevel().getFluidState(goal).isEmpty()
                    && NeedSensor.isStandable(helper.getLevel(), goal), "He must head for dry land");
                shelter.start();
            }
            if (helper.getTick() > 40 && !shelter.isComplete()) shelter.tick();
            if (helper.getTick() == 200) {
                helper.assertTrue(shelter.isComplete() && !shelter.getResult().isSuccess(), "No shelter in the water");
                helper.assertTrue(steve.getSteveInventory().count(Items.DIRT) == 12, "Nothing may be built");
                helper.succeed();
            }
        });
    }

    /** What is left of a felled tree hangs in the air; the next whole tree is the better choice. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 600)
    public static void steveIgnoresLogsAboveHisReach(GameTestHelper helper) {
        raiseLand(helper, 16, 2);
        BlockPos rest = new BlockPos(3, GROUND + 6, 0);
        for (int y = 0; y <= 1; y++) helper.setBlock(rest.above(y), Blocks.BIRCH_LOG);
        helper.setBlock(rest.above(2), Blocks.BIRCH_LEAVES);
        NeedsGameTests.growTree(helper, new BlockPos(-10, GROUND + 1, 0));
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND + 1, 0));
        steve.getSteveInventory().insert(new ItemStack(Items.BREAD, 16));
        steve.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        helper.succeedWhen(() -> helper.assertTrue(steve.getSteveInventory().getContents().stream()
            .anyMatch(stack -> stack.is(net.minecraft.tags.ItemTags.LOGS)), "He must fell the tree he can reach"));
    }

    /** Without a free slot he could not even craft the chest that gets him out of this. */
    @SteveGameTest(structure = "steve:empty", padding = 64, maxTicks = 3_000)
    public static void steveLeavesRubbleBehindWhenHisBagIsNearlyFull(GameTestHelper helper) {
        raiseLand(helper, 9, 14);
        for (int x = -8; x <= 8; x++) {
            for (int z = -8; z <= 8; z++) {
                for (int y = GROUND - 13; y <= GROUND - 3; y++) {
                    helper.setBlock(new BlockPos(x, y, z), switch (y % 5) {
                        case 0 -> Blocks.GRANITE;
                        case 1 -> Blocks.DIORITE;
                        case 2 -> Blocks.ANDESITE;
                        case 3 -> Blocks.TUFF;
                        default -> Blocks.STONE;
                    });
                }
            }
        }
        SteveEntity steve = spawn(helper, new BlockPos(0, GROUND + 1, 0));
        steve.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_PICKAXE));
        int slots = steve.getSteveInventory().getSlotCount();
        for (int slot = 0; slot < slots - 4; slot++) steve.getSteveInventory().insert(new ItemStack(Items.FLINT, 64));
        BaseAction prospect = new ProspectAction(steve,
            new Task("prospect", Map.of("resource", "minecraft:diamond_ore", "depth", -54)));
        prospect.start();
        helper.onEachTick(prospect::tick);
        helper.succeedWhen(() -> {
            helper.assertTrue(prospect.isComplete(), "Still digging: " + prospect.getDescription());
            int free = slots - steve.getSteveInventory().getContents().size();
            helper.assertTrue(free >= 2, "Rubble must not fill the last slots; free: " + free);
        });
    }
}
