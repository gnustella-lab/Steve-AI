package com.steve.ai.autonomy;

import com.steve.ai.SteveMod;
import com.steve.ai.action.Task;
import com.steve.ai.action.TaskValidator;
import com.steve.ai.autonomy.skills.ServerSkills;
import com.steve.ai.autonomy.skills.SkillBook;
import com.steve.ai.config.SteveConfig;
import com.steve.ai.entity.SteveEntity;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Watches how one Steve reaches his orders: records the ways the LLM found and reuses those that hold. */
final class SkillUse {
    private static final String TRIED = "skillTried";

    private final SteveEntity steve;
    /** The order whose steps are all known, from the first one on. */
    private UUID followed;
    private final List<Task> steps = new ArrayList<>();
    private boolean reusing;

    SkillUse(SteveEntity steve) {
        this.steve = steve;
    }

    void follow(AgentGoal goal) {
        followed = goal.getId();
        steps.clear();
        reusing = false;
    }

    /** From now on something is missing in the record, for example a prerequisite that ran in between. */
    void forget() {
        followed = null;
        steps.clear();
        reusing = false;
    }

    /** Steps of a trusted skill for this goal, tried once per goal, or an empty list. */
    List<Task> recall(AgentGoal goal) {
        SkillBook book = book();
        if (book == null || goal.getMetadata().containsKey(TRIED) || goal.getBudget().getLlmCalls() > 0) return List.of();
        List<Task> known = book.trusted(keyOf(goal)).orElse(List.of());
        if (known.isEmpty() || !known.stream().allMatch(TaskValidator::isValid)) return List.of();
        goal.putMetadata(TRIED, true);
        reusing = true;
        SteveMod.LOGGER.info("Steve '{}' reuses a skill for: {}", steve.getSteveName(), goal.getDescription());
        return known;
    }

    void succeeded(AgentGoal goal, Task task) {
        if (goal.getId().equals(followed) && task != null) steps.add(task);
    }

    /** A step failed, or all steps ran and the goal was still not reached. */
    void failed(AgentGoal goal) {
        SkillBook book = book();
        if (reusing && book != null) book.recordFailure(keyOf(goal));
        reusing = false;
    }

    /** Not the skill's fault. */
    void interrupted(AgentGoal goal) {
        if (reusing && goal != null) forget();
    }

    void completed(AgentGoal goal) {
        SkillBook book = book();
        boolean learned = goal.getId().equals(followed) && goal.getBudget().getLlmCalls() > 0;
        if (book != null && (learned || reusing) && SkillBook.isReusable(steps)) {
            book.recordSuccess(keyOf(goal), steps);
        }
        if (goal.getId().equals(followed)) forget();
        reusing = false;
    }

    private SkillBook book() {
        return SteveConfig.MAX_SKILLS.get() > 0 && steve.level() instanceof ServerLevel level
            ? ServerSkills.of(level.getServer()) : null;
    }

    /** Orders for the same item and amount share a skill, however they were worded. */
    private static String keyOf(AgentGoal goal) {
        GoalConstraints wanted = goal.getConstraints();
        return !wanted.targetItem().isBlank() && !wanted.requireDelivery()
            ? wanted.targetItem() + " x" + wanted.targetQuantity()
            : LocalGoalPlanner.normalize(goal.getDescription());
    }
}
