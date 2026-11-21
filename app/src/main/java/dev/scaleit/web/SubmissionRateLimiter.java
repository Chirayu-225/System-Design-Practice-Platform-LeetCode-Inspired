package dev.scaleit.web;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sliding-window rate limit per client. In memory, so the limit is per app instance:
 * with N instances behind a load balancer a client gets N times the limit. For a single
 * local instance that's fine; a multi-instance deployment would keep the window in Redis
 * or Postgres instead.
 */
@Component
public class SubmissionRateLimiter {

    private final SubmissionProperties props;
    private final Clock clock;
    private final Map<String, Deque<Instant>> windows = new ConcurrentHashMap<>();

    @Autowired // two constructors: tell Spring which one to use
    public SubmissionRateLimiter(SubmissionProperties props) {
        this(props, Clock.systemUTC());
    }

    SubmissionRateLimiter(SubmissionProperties props, Clock clock) {
        this.props = props;
        this.clock = clock;
    }

    public boolean tryAcquire(String client) {
        Instant now = clock.instant();
        Instant cutoff = now.minus(props.window());
        Deque<Instant> window = windows.computeIfAbsent(client, k -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && window.peekFirst().isBefore(cutoff)) {
                window.pollFirst();
            }
            if (window.size() >= props.perClient()) {
                return false;
            }
            window.addLast(now);
            return true;
        }
    }
}
