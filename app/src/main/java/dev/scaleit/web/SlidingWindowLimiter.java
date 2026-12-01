package dev.scaleit.web;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sliding-window limit per key, in memory (so per app instance; a multi-instance deployment would
 * keep the window in Redis or Postgres). Keys whose window has emptied are swept, so memory stays
 * bounded by the number of clients active within one window, not by every client ever seen.
 */
public class SlidingWindowLimiter {

    private static final int SWEEP_EVERY = 256;

    private final int limit;
    private final Duration window;
    private final Clock clock;
    private final Map<String, Deque<Instant>> windows = new ConcurrentHashMap<>();
    private int callsSinceSweep;

    public SlidingWindowLimiter(int limit, Duration window, Clock clock) {
        this.limit = limit;
        this.window = window;
        this.clock = clock;
    }

    public boolean tryAcquire(String key) {
        Instant now = clock.instant();
        Instant cutoff = now.minus(window);
        maybeSweep(cutoff);
        // compute() holds the map's lock for this key, so a concurrent sweep can't drop a deque we are using.
        boolean[] allowed = {false};
        windows.compute(key, (k, q) -> {
            Deque<Instant> d = q == null ? new ArrayDeque<>() : q;
            prune(d, cutoff);
            if (d.size() < limit) {
                d.addLast(now);
                allowed[0] = true;
            }
            return d;
        });
        return allowed[0];
    }

    /** True if the key has used its whole window (the next tryAcquire would be refused). Doesn't record anything. */
    public boolean isExhausted(String key) {
        Instant cutoff = clock.instant().minus(window);
        boolean[] full = {false};
        windows.computeIfPresent(key, (k, d) -> {
            prune(d, cutoff);
            full[0] = d.size() >= limit;
            return d;
        });
        return full[0];
    }

    /** Forget a key, e.g. failed logins after a successful one. */
    public void reset(String key) {
        windows.remove(key);
    }

    int trackedKeys() {
        return windows.size();
    }

    private void maybeSweep(Instant cutoff) {
        synchronized (this) {
            if (++callsSinceSweep < SWEEP_EVERY) {
                return;
            }
            callsSinceSweep = 0;
        }
        for (String key : windows.keySet()) {
            windows.computeIfPresent(key, (k, d) -> {
                prune(d, cutoff);
                return d.isEmpty() ? null : d; // returning null removes the entry
            });
        }
    }

    private static void prune(Deque<Instant> d, Instant cutoff) {
        while (!d.isEmpty() && d.peekFirst().isBefore(cutoff)) {
            d.pollFirst();
        }
    }
}
