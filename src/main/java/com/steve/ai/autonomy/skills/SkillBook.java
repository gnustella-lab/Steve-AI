package com.steve.ai.autonomy.skills;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.steve.ai.action.Task;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Ways of reaching a goal that were seen to work. A skill is a list of tasks, never code, and every
 * reused task passes the same validation and permission checks as a new one.
 */
public final class SkillBook {
    public static final int TRUSTED_SUCCESSES = 3;
    private static final int MAX_FAILURES_IN_A_ROW = 2;
    private static final int MAX_STEPS = 16;
    private static final Gson GSON = new Gson();
    /** Steps with these parameters only make sense in one place or for one person. */
    private static final Set<String> BOUND_PARAMETERS = Set.of("x", "y", "z", "player", "playerUuid", "recipient");

    private final int capacity;
    /** Least recently used first. */
    private final Map<String, Skill> skills = new LinkedHashMap<>(16, 0.75F, true);

    public SkillBook(int capacity) {
        this.capacity = capacity;
    }

    public static boolean isReusable(List<Task> steps) {
        return !steps.isEmpty() && steps.size() <= MAX_STEPS && steps.stream()
            .allMatch(step -> step.getParameters().keySet().stream().noneMatch(BOUND_PARAMETERS::contains));
    }

    /** The goal was verified complete after these steps. */
    public void recordSuccess(String key, List<Task> steps) {
        Skill known = skills.get(key);
        // Every stored way has worked at least once; the shortest one is the least likely to fail.
        List<Task> best = known != null && known.steps.size() <= steps.size() ? known.steps : List.copyOf(steps);
        skills.put(key, new Skill(best, known == null ? 1 : known.successes + 1, 0));
        while (skills.size() > capacity) skills.remove(skills.keySet().iterator().next());
    }

    public void recordFailure(String key) {
        Skill known = skills.get(key);
        if (known == null) return;
        if (known.failures + 1 >= MAX_FAILURES_IN_A_ROW) {
            skills.remove(key);
        } else {
            skills.put(key, new Skill(known.steps, known.successes, known.failures + 1));
        }
    }

    public Optional<List<Task>> trusted(String key) {
        return Optional.ofNullable(skills.get(key))
            .filter(skill -> skill.successes >= TRUSTED_SUCCESSES).map(Skill::steps);
    }

    public int size() {
        return skills.size();
    }

    public CompoundTag save() {
        ListTag list = new ListTag();
        skills.forEach((key, skill) -> {
            CompoundTag entry = new CompoundTag();
            entry.putString("Key", key);
            entry.putInt("Successes", skill.successes);
            entry.putInt("Failures", skill.failures);
            ListTag steps = new ListTag();
            for (Task step : skill.steps) {
                CompoundTag saved = new CompoundTag();
                saved.putString("Action", step.getAction());
                saved.putString("Parameters", GSON.toJson(step.getParameters()));
                steps.add(saved);
            }
            entry.put("Steps", steps);
            list.add(entry);
        });
        CompoundTag tag = new CompoundTag();
        tag.put("Skills", list);
        return tag;
    }

    /** Full replacement. Damaged entries are skipped. */
    public void load(CompoundTag tag) {
        skills.clear();
        ListTag list = tag.getListOrEmpty("Skills");
        for (int i = 0; i < list.size() && skills.size() < capacity; i++) {
            CompoundTag entry = list.getCompoundOrEmpty(i);
            ListTag saved = entry.getListOrEmpty("Steps");
            List<Task> steps = new ArrayList<>();
            try {
                for (int step = 0; step < saved.size(); step++) {
                    CompoundTag task = saved.getCompoundOrEmpty(step);
                    Map<String, Object> parameters = GSON.fromJson(task.getStringOr("Parameters", "{}"),
                        new TypeToken<Map<String, Object>>() { }.getType());
                    steps.add(new Task(task.getStringOr("Action", ""), parameters));
                }
            } catch (RuntimeException damaged) {
                continue;
            }
            String key = entry.getStringOr("Key", "");
            if (key.isBlank() || !isReusable(steps)) continue;
            skills.put(key, new Skill(List.copyOf(steps), Math.max(0, entry.getIntOr("Successes", 0)),
                Math.max(0, entry.getIntOr("Failures", 0))));
        }
    }

    private record Skill(List<Task> steps, int successes, int failures) {
    }
}
