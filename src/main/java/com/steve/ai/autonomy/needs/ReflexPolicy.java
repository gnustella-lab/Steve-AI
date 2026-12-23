package com.steve.ai.autonomy.needs;

/** Chooses an immediate reaction from server facts. Never consults the LLM. */
public final class ReflexPolicy {
    public static final double FLEE_RANGE = 12;
    public static final double FIGHT_RANGE = 8;

    public enum Reflex { NONE, EAT, FIGHT, FLEE }

    /**
     * @param threatDistance blocks to the nearest mob that is after Steve, or infinity
     * @param explosive      the threat blows up at close range
     * @param sheltered      Steve is inside the shelter he built
     * @param fighting       the running action is already an attack
     * @param cornered       running did not shake the threat off, and it is within reach
     */
    public record Situation(float health, boolean hasFood, double threatDistance,
                            boolean explosive, boolean sheltered, boolean fighting,
                            boolean cornered) {
    }

    private final int fleeHealth;
    private final int eatHealth;

    public ReflexPolicy(int fleeHealth, int eatHealth) {
        this.fleeHealth = fleeHealth;
        this.eatHealth = eatHealth;
    }

    public Reflex decide(Situation situation) {
        boolean wantsFood = situation.hasFood() && situation.health() <= eatHealth;
        if (situation.sheltered()) return wantsFood ? Reflex.EAT : Reflex.NONE;

        double distance = situation.threatDistance();
        if (situation.explosive() && distance <= FIGHT_RANGE) return Reflex.FLEE;
        if (situation.health() <= fleeHealth && distance <= FLEE_RANGE) {
            return situation.cornered() ? Reflex.FIGHT : Reflex.FLEE;
        }
        if (distance <= FIGHT_RANGE) return situation.fighting() ? Reflex.NONE : Reflex.FIGHT;
        return wantsFood ? Reflex.EAT : Reflex.NONE;
    }
}
