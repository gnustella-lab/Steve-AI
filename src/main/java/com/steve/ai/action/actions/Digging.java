package com.steve.ai.action.actions;

import com.steve.ai.entity.SteveEntity;
import com.steve.ai.inventory.SteveInventory;
import com.steve.ai.security.PermissionManager;
import com.steve.ai.security.WildResources;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Set;

/**
 * Digs a passage one step at a time: down a stair, along a tunnel or up a stair.
 *
 * <p>A step is checked as a whole before the first block breaks. It never opens onto water or lava,
 * never touches a build and never leads over a drop.</p>
 */
public final class Digging {
    enum Status { WORKING, ARRIVED, FAILED, NO_TOOL }

    private static final int BREAK_DELAY = 10;
    private static final int SPARE_SLOTS = 3;
    private static final int MAX_STEP_TICKS = 240;
    private static final int BEDROCK_MARGIN = 6;
    private static final int HARMLESS_FALL = 3;
    /** Natural blocks that may fill a missing step. Cobblestone would look like somebody's build. */
    private static final List<String> FILLERS = List.of("minecraft:dirt", "minecraft:cobbled_deepslate",
        "minecraft:andesite", "minecraft:diorite", "minecraft:granite", "minecraft:tuff");

    /** About as long as a player needs for stone without a tool. */
    private static final int BARE_HANDS_DELAY = 150;

    private final SteveEntity steve;
    private final boolean escaping;
    private boolean wet;
    private final ServerLevel level;
    private BlockPos from;
    private BlockPos next;
    private int rise;
    private int ticks;
    private int delay;
    /** The block that bare hands have been working on during the delay. */
    private BlockPos inWork;

    Digging(SteveEntity steve) {
        this(steve, false);
    }

    /**
     * @param escaping he only wants to get out: bare hands will do, however slowly, and it does not
     *                 matter how far away from home he is
     */
    Digging(SteveEntity steve, boolean escaping) {
        this.escaping = escaping;
        this.steve = steve;
        this.level = (ServerLevel) steve.level();
    }

    /** True when a stair down can be started from where Steve stands. */
    public static boolean canStart(SteveEntity steve) {
        Digging digging = new Digging(steve);
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            if (digging.isSafe(steve.feetPosition(), direction, -1)
                    || digging.isSafe(steve.feetPosition(), direction, 0)) return true;
        }
        return false;
    }

    /**
     * Chooses the next step.
     *
     * @param rise -1 down, 0 level, 1 up
     * @return false when the step would not be safe
     */
    boolean begin(Direction direction, int rise) {
        return begin(direction, rise, false);
    }

    /** @param wet the step may lead through water or next to it, but never to lava */
    boolean begin(Direction direction, int rise, boolean wet) {
        this.wet = wet;
        BlockPos feet = steve.feetPosition();
        if (!isSafe(feet, direction, rise)) return false;
        this.from = feet;
        this.rise = rise;
        this.next = feet.relative(direction).above(rise);
        ticks = 0;
        return true;
    }

    /**
     * Straight down through the block under his feet, for a place without any side to go to: from a
     * pillar onto the next block, from a treetop through the leaves and down to the ground.
     */
    boolean beginDown() {
        wet = false;
        BlockPos feet = steve.feetPosition();
        BlockPos below = feet.below();
        if (below.getY() <= level.getMinY() + BEDROCK_MARGIN || !level.isLoaded(below)
                || !isPassable(below) && !mayRemove(below)) return false;
        BlockPos landing = landingUnder(below);
        if (landing == null) return false;
        this.from = feet;
        this.rise = -1;
        this.next = landing;
        ticks = 0;
        return true;
    }

    /** @return where he comes to stand once this block is gone, or null when the fall would hurt too much */
    private BlockPos landingUnder(BlockPos removed) {
        // Every block further costs one point; he keeps at least half of his health.
        int maxFall = HARMLESS_FALL + Math.max(0, (int) (steve.getHealth() - steve.getMaxHealth() / 2));
        BlockPos landing = removed;
        for (int fall = 1; fall <= maxFall; fall++) {
            if (carries(landing.below())) return landing;
            landing = landing.below();
            if (!isPassable(landing)) return null;
        }
        return null;
    }

    /** Where the step that was begun last leads. */
    BlockPos target() {
        return next;
    }

    /** True when the step leads into rock rather than into a passage that is already open. */
    boolean isUntouched(Direction direction, int rise) {
        return !isPassable(steve.feetPosition().relative(direction).above(rise));
    }

    /** True when the step needs a floor that is not there. */
    boolean isBridge(Direction direction, int rise) {
        BlockPos next = steve.feetPosition().relative(direction).above(rise);
        return !isFloor(next.below()) && !isSwimmable(next);
    }

    Status tick() {
        if (++ticks > MAX_STEP_TICKS) return Status.FAILED;
        if (delay > 0) {
            delay--;
            return Status.WORKING;
        }
        for (BlockPos position : cells(from, next, rise)) {
            if (isPassable(position)) continue;
            // Gravel may have fallen in, or somebody may have changed the place meanwhile.
            if (!mayRemove(position)) return Status.FAILED;
            return remove(position, hasRoomForRubble());
        }
        if (!carries(next.below()) && !isSwimmable(next) && !fill(next.below())) {
            BlockPos step = carriedFiller() == null ? usedStep(from, next.below()) : null;
            return step == null ? Status.FAILED : remove(step, true);
        }
        if (hasArrived()) {
            steve.getNavigation().stop();
            return Status.ARRIVED;
        }
        walk();
        return Status.WORKING;
    }

    private Status remove(BlockPos position, boolean collect) {
        BlockState state = level.getBlockState(position);
        if (state.requiresCorrectToolForDrops() && !holdPickaxeFor(state)) {
            if (!escaping) return Status.NO_TOOL;
            if (!position.equals(inWork)) {
                inWork = position;
                delay = BARE_HANDS_DELAY;
                ticks -= BARE_HANDS_DELAY;
                return Status.WORKING;
            }
        }
        inWork = null;
        steve.swing(InteractionHand.MAIN_HAND,
            net.minecraft.world.item.component.SwingAnimation.DEFAULT, true);
        delay = BREAK_DELAY;
        return steve.breakBlock(position, collect) ? Status.WORKING : Status.FAILED;
    }

    /** Keeps a few slots free for ore and for crafting; the rubble stays where it falls. */
    private boolean hasRoomForRubble() {
        SteveInventory inventory = steve.getSteveInventory();
        return inventory.getSlotCount() - inventory.getContents().size() > SPARE_SLOTS;
    }

    private boolean hasArrived() {
        BlockPos feet = steve.feetPosition();
        if (feet.equals(next) && steve.onGround()) return true;
        // Afloat he bobs up and down.
        return wet && steve.isInWater() && feet.getX() == next.getX() && feet.getZ() == next.getZ()
            && Math.abs(feet.getY() - next.getY()) <= 1;
    }

    private void walk() {
        Vec3 target = Vec3.atBottomCenterOf(next);
        steve.getNavigation().stop();
        steve.getMoveControl().setWantedPosition(target.x, target.y, target.z, 1.0);
        if ((rise > 0 && steve.onGround() || steve.isInWater()) && steve.getY() < target.y - 0.1) steve.getJumpControl().jump();
    }

    /** Puts the plainest suitable pickaxe into the hand, so that the good one lasts. */
    private boolean holdPickaxeFor(BlockState state) {
        steve.syncEquipmentToInventory();
        SteveInventory inventory = steve.getSteveInventory();
        boolean ready = inventory.holdSlowest(stack -> stack.isCorrectToolForDrops(state), state);
        steve.syncEquipmentFromInventory();
        return ready;
    }

    // ── Safety ──────────────────────────────────────────────────────

    private boolean isSafe(BlockPos feet, Direction direction, int rise) {
        BlockPos next = feet.relative(direction).above(rise);
        if (next.getY() <= level.getMinY() + BEDROCK_MARGIN && rise < 0) return false;
        for (BlockPos position : cells(feet, next, rise)) {
            if (!level.isLoaded(position) || !isDryEnough(position)) return false;
            if (!isPassable(position) && !mayRemove(position)) return false;
        }
        // Digging takes longer than he can hold his breath.
        if (wet && !level.getFluidState(next.above()).isEmpty() && !steve.isEyeInFluid(FluidTags.WATER)) return false;
        if (isSwimmable(next)) return true;
        BlockPos floor = next.below();
        return level.getFluidState(floor).isEmpty()
            && (isFloor(floor) || level.getBlockState(floor).canBeReplaced() && isUnderRock(next)
                && (carriedFiller() != null || usedStep(feet, floor) != null));
    }

    /** Every block that has to be open for the step, top first so that nothing falls on the way. */
    private static List<BlockPos> cells(BlockPos feet, BlockPos next, int rise) {
        if (next.getX() == feet.getX() && next.getZ() == feet.getZ()) return List.of(feet.above(), feet.below());
        if (rise < 0) return List.of(feet.above(), next.above(2), next.above(), next);
        if (rise > 0) return List.of(feet.above(2), feet.above(), next.above(), next);
        return List.of(feet.above(), next.above(), next);
    }

    private boolean isPassable(BlockPos position) {
        return level.getBlockState(position).getCollisionShape(level, position).isEmpty()
            && isDryEnough(position);
    }

    private boolean isDryEnough(BlockPos position) {
        FluidState fluid = level.getFluidState(position);
        return fluid.isEmpty() || wet && fluid.is(FluidTags.WATER);
    }

    /** Water that carries him, so that the step needs no floor. */
    private boolean isSwimmable(BlockPos feet) {
        return wet && (level.getFluidState(feet).is(FluidTags.WATER) || level.getFluidState(feet.below()).is(FluidTags.WATER));
    }

    /** Under the open sky a missing floor means the end of the land, not a gap in a cave. */
    private boolean isUnderRock(BlockPos feet) {
        return level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, feet.getX(), feet.getZ()) > feet.getY() + 1;
    }

    private boolean isFloor(BlockPos position) {
        return level.getBlockState(position).isFaceSturdy(level, position, Direction.UP);
    }

    /** Leaves are no ground to build on, but nobody falls through them. */
    private boolean carries(BlockPos position) {
        return isFloor(position) || level.getBlockState(position).is(BlockTags.LEAVES);
    }

    private boolean mayRemove(BlockPos position) {
        for (Direction direction : Direction.values()) {
            if (!isDryEnough(position.relative(direction))) return false;
        }
        if (PermissionManager.getInstance().isProtected(level, position)) return false;
        Set<BlockPos> own = steve.getMemory().getNeeds().getPlacedChests();
        if (escaping) return WildResources.isNaturalObstacle(level, position, own);
        return WildResources.isWild(level, position, own)
            && steve.getAutonomyController().mayDig(position);
    }

    // ── Missing floor ───────────────────────────────────────────────

    private boolean fill(BlockPos position) {
        Item filler = carriedFiller();
        if (filler == null || !(filler instanceof BlockItem blockItem)
                || !level.getBlockState(position).canBeReplaced()
                || !level.getFluidState(position).isEmpty()
                || PermissionManager.getInstance().isProtected(level, position)) return false;
        if (!level.setBlock(position, blockItem.getBlock().defaultBlockState(), Block.UPDATE_ALL)) return false;
        steve.getSteveInventory().remove(filler, 1);
        return true;
    }

    /** A block hanging in the air behind him, most likely his own last step, that can serve again as the next one. */
    private BlockPos usedStep(BlockPos feet, BlockPos floor) {
        for (BlockPos position : BlockPos.betweenClosed(feet.offset(-2, -3, -2), feet.offset(2, 0, 2))) {
            if (position.equals(feet.below()) || position.equals(floor) || !level.isLoaded(position)) continue;
            BlockState state = level.getBlockState(position);
            if (FILLERS.contains(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString())
                    && level.getBlockState(position.below()).isAir() && mayRemove(position)
                    && (!state.requiresCorrectToolForDrops() || holdPickaxeFor(state))) return position.immutable();
        }
        return null;
    }

    private Item carriedFiller() {
        return steve.getSteveInventory().getContents().stream().map(ItemStack::getItem)
            .filter(item -> FILLERS.contains(BuiltInRegistries.ITEM.getKey(item).toString())
                && !(Block.byItem(item) instanceof FallingBlock))
            .findFirst().orElse(null);
    }
}
