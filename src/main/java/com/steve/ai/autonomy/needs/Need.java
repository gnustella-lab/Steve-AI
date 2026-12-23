package com.steve.ai.autonomy.needs;

/** What a self-directed Steve cares about, in the order that breaks ties between equal bars. */
public enum Need {
    HEALTH("Recover health"),
    FOOD("Stock up on food"),
    SHELTER("Find shelter for the night"),
    KIT("Get basic tools"),
    SPACE("Free inventory space");

    private final String goalDescription;

    Need(String goalDescription) {
        this.goalDescription = goalDescription;
    }

    public String goalDescription() {
        return goalDescription;
    }

    /** Returns null for anything that is not a persisted need name. */
    public static Need tryParse(Object value) {
        if (value == null) return null;
        try {
            return valueOf(String.valueOf(value));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
