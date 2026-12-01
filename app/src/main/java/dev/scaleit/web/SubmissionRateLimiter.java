package dev.scaleit.web;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;

/** Submissions per user per window (see SubmissionProperties). Keyed by user id, not IP, now that there are accounts. */
@Component
public class SubmissionRateLimiter {

    private final SlidingWindowLimiter limiter;

    @Autowired // two constructors: tell Spring which one to use
    public SubmissionRateLimiter(SubmissionProperties props) {
        this(props, Clock.systemUTC());
    }

    SubmissionRateLimiter(SubmissionProperties props, Clock clock) {
        this.limiter = new SlidingWindowLimiter(props.perClient(), props.window(), clock);
    }

    public boolean tryAcquire(String client) {
        return limiter.tryAcquire(client);
    }
}
