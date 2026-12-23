package com.steve.ai.autonomy.needs;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AutonomousActionsTest {
    @Test
    void parsesACommaSeparatedServerList() {
        assertEquals(Set.of("gather", "craft"), AutonomousActions.parse(" Gather, craft ,,"));
    }

    @Test
    void emptyListAuthorizesNothing() {
        assertEquals(Set.of(), AutonomousActions.parse(""));
        assertEquals(Set.of(), AutonomousActions.parse(null));
    }

    @Test
    void defaultListNeverIncludesGivingOrBuildingStructures() {
        Set<String> defaults = AutonomousActions.parse(AutonomousActions.DEFAULT);
        assertTrue(defaults.containsAll(Set.of("gather", "craft", "attack", "shelter", "deposit_item")));
        assertTrue(java.util.Collections.disjoint(defaults, Set.of("give_item", "drop_item", "build", "say")));
    }
}
