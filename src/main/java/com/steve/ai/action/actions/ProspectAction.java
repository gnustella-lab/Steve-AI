package com.steve.ai.action.actions;

import com.steve.ai.action.ActionResult;
import com.steve.ai.action.Task;
import com.steve.ai.entity.SteveEntity;
import com.steve.ai.perception.BlockSearch;
import com.steve.ai.util.ModApi;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Digs a stair down to a useful depth and a tunnel from there, until the wanted block shows in a wall.
 * It ends after a while even without a find, so that Steve can look after himself in between.
 */
public final class ProspectAction extends BaseAction {
    private static final int MAX_STEPS = 24;
    private static final int LOOK_RADIUS = 5;
    private static final int LOOK_BUDGET = 8 * 4_096;
    /** On low ground the wanted depth may already be reached at the surface, where there is no rock. */
    private static final int MIN_COVER = 8;

    private Set<Block> wanted = Set.of();
    private int depth;
    private int steps;
    private Direction heading;
    private Digging digging;
    private boolean stepping;

    public ProspectAction(SteveEntity steve, Task task) {
        super(steve, task);
    }

    @Override
    protected void onStart() {
        wanted = blocks(task.getStringParameter("resource"));
        depth = task.getIntParameter("depth", 16);
        if (wanted.isEmpty()) {
            result = ActionResult.failure(ActionResult.ERROR_VALIDATION, "Unknown resource to prospect for").build();
            return;
        }
        heading = steve.getDirection();
        digging = new Digging(steve);
        steve.getNavigation().stop();
    }

    @Override
    protected void onTick() {
        if (!stepping) {
            nextStep();
            return;
        }
        switch (digging.tick()) {
            case WORKING -> { }
            case ARRIVED -> {
                stepping = false;
                steps++;
            }
            case FAILED -> result = ActionResult.failure(ActionResult.ERROR_BLOCKED, "The passage could not be dug")
                .retryable(true).requiresReplanning(true).build();
            case NO_TOOL -> result = ActionResult.failure(ActionResult.ERROR_TOOL_MISSING,
                "A pickaxe is required to dig on").observation("required_tool", "wooden_pickaxe").build();
        }
    }

    private void nextStep() {
        if (isInSight()) {
            result = ActionResult.success("Found " + task.getStringParameter("resource") + " after " + steps + " steps")
                .observation("found", true).build();
            return;
        }
        if (steps >= MAX_STEPS) {
            result = ActionResult.success("Dug " + steps + " steps").observation("found", false).build();
            return;
        }
        if (shouldGoDown() && turnAndBegin(-1) || turnAndBegin(0)) {
            stepping = true;
            return;
        }
        result = ActionResult.failure(ActionResult.ERROR_BLOCKED, "There is no safe way to dig from here")
            .retryable(true).requiresReplanning(true).build();
    }

    private boolean shouldGoDown() {
        int surface = steve.level().getHeight(Heightmap.Types.OCEAN_FLOOR, steve.getBlockX(), steve.getBlockZ());
        return steve.getBlockY() > depth || surface - steve.getBlockY() < MIN_COVER;
    }

    /** Prefers rock over open passages and going on over turning; never goes straight back. */
    private boolean turnAndBegin(int rise) {
        List<Direction> options = new ArrayList<>(List.of(heading, heading.getClockWise(), heading.getCounterClockWise()));
        options.sort(Comparator.comparing(direction -> !digging.isUntouched(direction, rise)));
        for (Direction direction : options) {
            if (digging.begin(direction, rise)) {
                heading = direction;
                return true;
            }
        }
        return false;
    }

    private boolean isInSight() {
        BlockSearch search = new BlockSearch((ServerLevel) steve.level(), steve.feetPosition(), LOOK_RADIUS,
            state -> wanted.contains(state.getBlock()),
            position -> steve.getAutonomyController().mayTake(position));
        search.advance(LOOK_BUDGET);
        return search.nearest() != null;
    }

    /** The block itself and, for ores, its form in deep rock. */
    private static Set<Block> blocks(String resource) {
        if (resource == null || resource.isBlank()) return Set.of();
        String path = GatherResourceAction.normalizeResource(resource);
        path = path.substring(path.indexOf(':') + 1).replace("deepslate_", "");
        return Stream.of(path, "deepslate_" + path).map(name -> Identifier.tryParse("minecraft:" + name))
            .filter(java.util.Objects::nonNull).map(ModApi::block)
            .filter(block -> block != null && block != Blocks.AIR).collect(Collectors.toUnmodifiableSet());
    }

    @Override
    protected void onCancel() {
        steve.getNavigation().stop();
    }

    @Override
    public String getDescription() {
        return "Dig for " + task.getStringParameter("resource") + " (" + steps + " steps)";
    }
}
