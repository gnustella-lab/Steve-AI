package com.steve.ai.autonomy.life;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Decides when something that failed is worth another try. Every failure in a row doubles the wait, so
 * that a hopeless wish, such as food where no animals live, does not keep interrupting everything else.
 */
public final class Backoff {
    private record Failure(int inARow, long retryAt) {
    }

    private final long longestWait;
    private final Map<String, Failure> failures = new HashMap<>();

    public Backoff(long longestWait) {
        this.longestWait = longestWait;
    }

    public void failed(String name, long now, long firstWait) {
        Failure last = failures.get(name);
        int inARow = last == null ? 1 : last.inARow() + 1;
        long wait = firstWait;
        for (int i = 1; i < inARow && wait < longestWait; i++) wait *= 2;
        failures.put(name, new Failure(inARow, now + Math.min(wait, Math.max(firstWait, longestWait))));
    }

    public void succeeded(String name) {
        failures.remove(name);
    }

    public boolean isWaiting(String name, long now) {
        Failure failure = failures.get(name);
        return failure != null && now < failure.retryAt();
    }

    public Set<String> waiting(long now) {
        return failures.keySet().stream().filter(name -> isWaiting(name, now)).collect(Collectors.toUnmodifiableSet());
    }

    public void clear() {
        failures.clear();
    }
}
