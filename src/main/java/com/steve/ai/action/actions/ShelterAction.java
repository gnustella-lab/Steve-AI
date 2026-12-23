package com.steve.ai.action.actions;

import com.steve.ai.action.ActionResult;
import com.steve.ai.action.Task;
import com.steve.ai.autonomy.needs.NeedSensor;
import com.steve.ai.autonomy.needs.Shelter;
import com.steve.ai.entity.SteveEntity;
import com.steve.ai.security.PermissionManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Closes a one-block room around Steve, waits there until morning and takes it down again. */
public final class ShelterAction extends BaseAction {
    private static final int PLACE_DELAY = 4;
    private static final int MAX_BUILD_TICKS = 400;
    private static final int MAX_WAIT_TICKS = 24_000;
    private static final double CENTERED = 0.15;

    private BlockPos feet;
    private int ticksRunning;

    public ShelterAction(SteveEntity steve, Task task) {
        super(steve, task);
    }

    @Override
    protected void onStart() {
        feet = steve.feetPosition();
        steve.getNavigation().stop();
        if (!Shelter.isDry((ServerLevel) steve.level(), feet)) result = inTheWater();
    }

    private static ActionResult inTheWater() {
        return ActionResult.failure(ActionResult.ERROR_BLOCKED, "No shelter in the water")
            .retryable(true).requiresReplanning(true).build();
    }

    @Override
    protected void onTick() {
        ticksRunning++;
        ServerLevel level = (ServerLevel) steve.level();
        List<BlockPos> missing = Shelter.missingWalls(level, feet);
        boolean moved = !steve.feetPosition().equals(feet);
        if (missing.isEmpty() && !moved) {
            waitForMorning();
            return;
        }
        if (ticksRunning > MAX_BUILD_TICKS) {
            abandon(ActionResult.failure(ActionResult.ERROR_TIMEOUT, "Could not close the shelter")
                .requiresReplanning(true).build());
            return;
        }
        if (!steve.onGround()) return;
        if (moved) {
            startOver(level);
            return;
        }
        if (!isCentered()) {
            Vec3 center = Vec3.atBottomCenterOf(feet);
            steve.getMoveControl().setWantedPosition(center.x, center.y, center.z, 0.6);
            return;
        }
        if (ticksRunning % PLACE_DELAY == 0) placeWall(level, missing.get(0));
    }

    /** He fell or was pushed; the walls belong around the place where he stands now. */
    private void startOver(ServerLevel level) {
        if (steve.getMemory().getNeeds().hasShelter()) Shelter.open(steve);
        feet = steve.feetPosition();
        if (!Shelter.isDry(level, feet)) result = inTheWater();
    }

    private void waitForMorning() {
        steve.getNavigation().stop();
        if (NeedSensor.isNight(steve) && ticksRunning < MAX_WAIT_TICKS) return;
        Shelter.open(steve);
        result = ActionResult.success("Stayed in a shelter until morning").build();
    }

    private void placeWall(ServerLevel level, BlockPos position) {
        if (PermissionManager.getInstance().isProtected(level, position)) {
            abandon(ActionResult.failure(ActionResult.ERROR_PROTECTED,
                "Cannot build a shelter inside a protected region").requiresReplanning(true).build());
            return;
        }
        // Never wall somebody in or push them away; wait until they have moved.
        if (!level.getEntitiesOfClass(LivingEntity.class, new AABB(position), entity -> entity != steve).isEmpty()) {
            return;
        }
        Block block = Shelter.carriedBlock(steve);
        if (block == null) {
            abandon(ActionResult.failure(ActionResult.ERROR_RESOURCE, "Not enough blocks for a shelter")
                .requiresReplanning(true).build());
            return;
        }
        if (!level.setBlock(position, block.defaultBlockState(), Block.UPDATE_ALL)) return;
        steve.getSteveInventory().remove(block.asItem(), 1);
        steve.getMemory().getNeeds().addShelterBlock(position);
    }

    private boolean isCentered() {
        Vec3 center = Vec3.atBottomCenterOf(feet);
        return Math.abs(steve.getX() - center.x) < CENTERED && Math.abs(steve.getZ() - center.z) < CENTERED;
    }

    private void abandon(ActionResult failure) {
        Shelter.open(steve);
        result = failure;
    }

    @Override
    protected void onCancel() {
        // A Steve that is being saved keeps his walls; they are remembered and handled after loading.
        if (!steve.isUnloading()) Shelter.open(steve);
    }

    @Override
    public String getDescription() {
        return "Stay in a shelter until morning";
    }
}
