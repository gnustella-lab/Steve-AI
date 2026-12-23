package com.steve.ai.action.actions;

import com.steve.ai.action.ActionResult;
import com.steve.ai.action.Task;
import com.steve.ai.config.SteveConfig;
import com.steve.ai.entity.SteveEntity;
import com.steve.ai.memory.WorldFact;
import com.steve.ai.perception.BlockSearch;
import com.steve.ai.security.PermissionManager;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/**
 * Finds the nearest visible block of a resource in loaded chunks, walks to it and remembers it.
 * Never teleports and never digs.
 */
public final class SearchResourceAction extends BaseAction {
    private static final int MAX_WALK_TICKS = 1_200;
    private static final long FACT_LIFETIME_TICKS = 24_000L;

    private String resource;
    private int maxDistance;
    private int walkTicks;
    private BlockSearch search;
    private BlockPos foundPosition;
    private Approach approach;

    public SearchResourceAction(SteveEntity steve, Task task) {
        super(steve, task);
    }

    @Override
    protected void onStart() {
        resource = task.getStringParameter("resource");
        maxDistance = Math.max(4, Math.min(64,
            task.getIntParameter("maxDistance", SteveConfig.AUTONOMY_SEARCH_RADIUS.get())));

        if (resource == null || resource.isBlank() || !(steve.level() instanceof ServerLevel level)) {
            result = ActionResult.failure(ActionResult.ERROR_VALIDATION,
                "A server-side resource and search radius are required").build();
            return;
        }
        Block target = parseBlock(GatherResourceAction.normalizeResource(resource));
        if (target == Blocks.AIR) {
            result = ActionResult.failure(ActionResult.ERROR_VALIDATION,
                "Unknown searchable resource: " + resource).build();
            return;
        }
        search = new BlockSearch(level, steve.blockPosition(), maxDistance,
            state -> state.is(target),
            position -> !PermissionManager.getInstance().isProtected(level, position)
                && steve.getAutonomyController().mayTake(position));
    }

    @Override
    protected void onTick() {
        if (foundPosition == null) {
            if (!search.advance(SteveConfig.AUTONOMY_SEARCH_BLOCKS_PER_TICK.get())) return;
            foundPosition = search.nearest();
            if (foundPosition == null) {
                fail(ActionResult.ERROR_RESOURCE, "No " + resource + " was observed in range");
                return;
            }
            approach = new Approach(steve, foundPosition);
        }

        switch (approach.tick()) {
            case WALKING -> {
                if (++walkTicks > MAX_WALK_TICKS) {
                    steve.getMemory().getNeeds().addUnreachable(foundPosition);
                    fail(ActionResult.ERROR_PATHING, "Could not walk to " + resource + " in time");
                }
            }
            case UNREACHABLE -> {
                steve.getMemory().getNeeds().addUnreachable(foundPosition);
                fail(ActionResult.ERROR_PATHING, "No path to " + resource);
            }
            case ARRIVED -> arrive();
        }
    }

    private void arrive() {
        steve.getNavigation().stop();
        ServerLevel level = (ServerLevel) steve.level();
        steve.getMemory().rememberWorldFact(new WorldFact(WorldFact.Kind.RESOURCE, resource,
            level.dimension().identifier().toString(), foundPosition, level.getServer().getTickCount(),
            1.0, FACT_LIFETIME_TICKS, java.util.Map.of()));
        result = ActionResult.success("Found " + resource + " at " + foundPosition.toShortString())
            .observation("resource", resource)
            .observation("x", foundPosition.getX())
            .observation("y", foundPosition.getY())
            .observation("z", foundPosition.getZ())
            .build();
    }

    private void fail(String code, String message) {
        steve.getNavigation().stop();
        result = ActionResult.failure(code, message)
            .retryable(true).requiresReplanning(true)
            .observation("searched", maxDistance).build();
    }

    @Override
    protected void onCancel() {
        steve.getNavigation().stop();
    }

    @Override
    public String getDescription() {
        return "Search for " + (resource == null ? task.getStringParameter("resource") : resource)
            + " within " + maxDistance + " blocks";
    }

    private static Block parseBlock(String name) {
        Identifier id = Identifier.tryParse(name.contains(":") ? name : "minecraft:" + name);
        return id == null ? Blocks.AIR : com.steve.ai.util.ModApi.block(id);
    }
}
