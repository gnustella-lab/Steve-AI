package com.steve.ai.autonomy.life;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;

import java.util.LinkedHashSet;
import java.util.Set;

/** What one Steve has been through: deaths, finished advancements and a few totals. Survives death. */
public final class LifeRecord {
    private static final long DAY = 24_000;
    private static final int MAX_ADVANCEMENTS = 512;

    private BlockPos deathSpot;
    private String deathDimension = "";
    private long deathTime;
    private boolean itemsLost;
    private long deathDay = -1;
    private int deathsToday;
    private int deaths;
    private final Set<String> advancements = new LinkedHashSet<>();
    private int goalsCompleted;
    private int goalsBlocked;
    private int llmCalls;
    private long ticks;
    private long idleTicks;

    /** @return the game time at which Steve may come back */
    public long recordDeath(BlockPos spot, String dimension, long now, int delay, int maximumPerDay) {
        long day = now / DAY;
        if (day != deathDay) {
            deathDay = day;
            deathsToday = 0;
        }
        deathSpot = spot.immutable();
        deathDimension = dimension;
        deathTime = now;
        itemsLost = true;
        deaths++;
        deathsToday++;
        return deathsToday > maximumPerDay ? (day + 1) * DAY : now + delay;
    }

    public boolean hasLostItems(long now, int patience) {
        return itemsLost && now - deathTime <= patience;
    }

    public void forgetLostItems() { itemsLost = false; }
    public BlockPos getDeathSpot() { return deathSpot; }
    public String getDeathDimension() { return deathDimension; }
    public int getDeaths() { return deaths; }
    public int getLlmCalls() { return llmCalls; }

    public Set<String> getAdvancements() { return Set.copyOf(advancements); }

    public void finishAdvancement(String id) {
        if (advancements.size() < MAX_ADVANCEMENTS) advancements.add(id);
    }

    public void countGoal(boolean completed) {
        if (completed) goalsCompleted++;
        else goalsBlocked++;
    }

    public void countLlmCall() { llmCalls++; }

    public void countTick(boolean idle) {
        ticks++;
        if (idle) idleTicks++;
    }

    public String summary() {
        return "days=" + String.format(java.util.Locale.ROOT, "%.1f", ticks / (double) DAY) + ", deaths=" + deaths
            + ", llmCalls=" + llmCalls + ", goalsCompleted=" + goalsCompleted + ", goalsBlocked=" + goalsBlocked
            + ", idle=" + (ticks == 0 ? 0 : 100 * idleTicks / ticks) + "%, advancements=" + advancements.size();
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        if (deathSpot != null) {
            tag.putLong("DeathSpot", deathSpot.asLong());
            tag.putString("DeathDimension", deathDimension);
        }
        tag.putLong("DeathTime", deathTime);
        tag.putBoolean("ItemsLost", itemsLost);
        tag.putLong("DeathDay", deathDay);
        tag.putInt("DeathsToday", deathsToday);
        tag.putInt("Deaths", deaths);
        ListTag finished = new ListTag();
        advancements.forEach(id -> finished.add(StringTag.valueOf(id)));
        tag.put("Advancements", finished);
        tag.putInt("GoalsCompleted", goalsCompleted);
        tag.putInt("GoalsBlocked", goalsBlocked);
        tag.putInt("LlmCalls", llmCalls);
        tag.putLong("Ticks", ticks);
        tag.putLong("IdleTicks", idleTicks);
        return tag;
    }

    /** Full replacement: anything missing from the tag is forgotten. */
    public void load(CompoundTag tag) {
        deathSpot = tag.getLong("DeathSpot").map(BlockPos::of).orElse(null);
        deathDimension = tag.getStringOr("DeathDimension", "");
        deathTime = tag.getLongOr("DeathTime", 0L);
        itemsLost = deathSpot != null && tag.getBooleanOr("ItemsLost", false);
        deathDay = tag.getLongOr("DeathDay", -1L);
        deathsToday = tag.getIntOr("DeathsToday", 0);
        deaths = tag.getIntOr("Deaths", 0);
        advancements.clear();
        ListTag finished = tag.getListOrEmpty("Advancements");
        for (int i = 0; i < finished.size(); i++) finishAdvancement(finished.getStringOr(i, ""));
        goalsCompleted = tag.getIntOr("GoalsCompleted", 0);
        goalsBlocked = tag.getIntOr("GoalsBlocked", 0);
        llmCalls = tag.getIntOr("LlmCalls", 0);
        ticks = tag.getLongOr("Ticks", 0L);
        idleTicks = tag.getLongOr("IdleTicks", 0L);
    }
}
