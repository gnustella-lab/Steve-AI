package com.steve.ai.action.actions;

import com.steve.ai.action.ActionResult;
import com.steve.ai.action.Task;
import com.steve.ai.autonomy.needs.NeedSensor;
import com.steve.ai.entity.SteveEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Digs a stair up until Steve can walk away over the ground. */
public final class SurfaceAction extends BaseAction {
    private static final int MAX_STEPS = 400;
    /** Down only helps when everything on this level has been tried more than once. */
    private static final int DOWN_PENALTY = 3;
    private static final int BRIDGE_PENALTY = 4;
    private static final int WATER_PENALTY = 2;
    /** A step that failed comes last, but it may work later from another side. */
    private static final int FAILED_PENALTY = 5;
    private static final int MAX_FAILURES_IN_A_ROW = 12;

    private final Map<BlockPos, Integer> visits = new HashMap<>();
    private int steps;
    private int failures;
    private int failuresInARow;
    private Direction heading;
    private Digging digging;
    private boolean stepping;

    public SurfaceAction(SteveEntity steve, Task task) {
        super(steve, task);
    }

    @Override
    protected void onStart() {
        heading = steve.getDirection();
        digging = new Digging(steve, true);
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
                failuresInARow = 0;
            }
            case FAILED, NO_TOOL -> stepFailed();
        }
    }

    /** Sand or water came in, or he slipped off. Another direction may still work. */
    private void stepFailed() {
        stepping = false;
        failures++;
        visits.merge(digging.target(), FAILED_PENALTY, Integer::sum);
        if (++failuresInARow >= MAX_FAILURES_IN_A_ROW) fail("The way up could not be dug");
    }

    private void nextStep() {
        if (!NeedSensor.isUnderground(steve)) {
            result = ActionResult.success("Back at the surface after " + steps + " steps").build();
        } else if (steps + failures >= MAX_STEPS) {
            fail("The surface is too far away");
        } else if (beginBestStep()) {
            stepping = true;
        } else {
            fail("There is no safe way up from here");
        }
    }

    /**
     * Where he has been least often comes first, then up before level before down. Under a lake this
     * leads him along until a way up opens, instead of round and round through his own tunnels.
     */
    private boolean beginBestStep() {
        BlockPos here = steve.feetPosition();
        visits.merge(here, 1, Integer::sum);
        record Option(Direction direction, int rise, boolean wet, int cost) { }
        List<Option> options = new ArrayList<>();
        for (int rise : new int[]{1, 0, -1}) {
            for (Direction direction : List.of(heading, heading.getClockWise(), heading.getCounterClockWise(),
                    heading.getOpposite())) {
                int cost = visits.getOrDefault(here.relative(direction).above(rise), 0) + (rise < 0 ? DOWN_PENALTY : 0)
                    + (digging.isBridge(direction, rise) ? BRIDGE_PENALTY : 0);
                options.add(new Option(direction, rise, false, cost));
                options.add(new Option(direction, rise, true, cost + WATER_PENALTY));
            }
        }
        options.sort(Comparator.comparingInt(Option::cost));
        for (Option option : options) {
            if (digging.begin(option.direction(), option.rise(), option.wet())) {
                heading = option.direction();
                return true;
            }
        }
        return digging.beginDown();
    }

    private void fail(String message) {
        result = ActionResult.failure(ActionResult.ERROR_BLOCKED,
                message + " at " + steve.feetPosition().toShortString())
            .retryable(true).requiresReplanning(true).build();
    }

    @Override
    protected void onCancel() {
        steve.getNavigation().stop();
    }

    @Override
    public String getDescription() {
        return "Dig up to the surface (" + steps + " steps)";
    }
}
