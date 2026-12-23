package com.steve.ai.autonomy.needs;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** Server-owned list of the actions a Steve may start on his own initiative. */
public final class AutonomousActions {
    public static final String DEFAULT = "pathfind,search_resource,gather,mine,craft,smelt,attack,"
        + "pickup_item,consume_item,equip_item,withdraw_item,deposit_item,place,shelter,"
        + "inspect_inventory,follow,prospect,surface";

    private AutonomousActions() {
    }

    public static Set<String> parse(String commaSeparated) {
        if (commaSeparated == null) return Set.of();
        return Arrays.stream(commaSeparated.split(","))
            .map(name -> name.trim().toLowerCase(Locale.ROOT))
            .filter(name -> !name.isEmpty())
            .collect(Collectors.toUnmodifiableSet());
    }
}
