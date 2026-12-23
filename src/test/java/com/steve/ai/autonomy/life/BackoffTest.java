package com.steve.ai.autonomy.life;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackoffTest {
    private final Backoff backoff = new Backoff(10_000);

    @Test
    void whatFailedWaitsForItsNextTry() {
        backoff.failed("FOOD", 100, 1_000);
        assertEquals(Set.of("FOOD"), backoff.waiting(1_099));
        assertEquals(Set.of(), backoff.waiting(1_100));
    }

    @Test
    void everyFurtherFailureDoublesTheWaitUpToALimit() {
        long now = 0;
        for (long wait : new long[]{1_000, 2_000, 4_000, 8_000, 10_000, 10_000}) {
            backoff.failed("FOOD", now, 1_000);
            assertTrue(backoff.isWaiting("FOOD", now + wait - 1), "wait " + wait);
            assertFalse(backoff.isWaiting("FOOD", now + wait), "wait " + wait);
            now += wait;
        }
    }

    @Test
    void successStartsOver() {
        backoff.failed("FOOD", 0, 1_000);
        backoff.failed("FOOD", 1_000, 1_000);
        backoff.succeeded("FOOD");
        assertFalse(backoff.isWaiting("FOOD", 1_001));
        backoff.failed("FOOD", 2_000, 1_000);
        assertFalse(backoff.isWaiting("FOOD", 3_000));
    }

    @Test
    void differentThingsWaitOnTheirOwn() {
        backoff.failed("FOOD", 0, 1_000);
        assertFalse(backoff.isWaiting("KIT", 1));
        backoff.clear();
        assertEquals(Set.of(), backoff.waiting(1));
    }
}
