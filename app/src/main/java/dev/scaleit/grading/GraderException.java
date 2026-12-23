package dev.scaleit.grading;

import java.time.Duration;
import java.util.Set;

/**
 * Anything that went wrong talking to, or trusting, the grader.
 * The code and the retryable flag decide what the job queue does next; the message is for logs only.
 */
public class GraderException extends RuntimeException {

    /** Failures that come from the grader's host, not the grader: it is down, restarting or waking up. */
    private static final Set<String> NOT_ANSWERING = Set.of("GRADER_UNREACHABLE", "GRADER_HTTP_429",
            "GRADER_HTTP_502", "GRADER_HTTP_503", "GRADER_HTTP_504");

    private final String code;
    private final boolean retryable;
    private final Duration retryAfter;

    public GraderException(String code, boolean retryable, Duration retryAfter, String message) {
        super(message);
        this.code = code;
        this.retryable = retryable;
        this.retryAfter = retryAfter;
    }

    public GraderException(String code, boolean retryable, String message) {
        this(code, retryable, null, message);
    }

    public GraderException(String code, boolean retryable, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.retryable = retryable;
        this.retryAfter = null;
    }

    public String code() { return code; }
    public boolean retryable() { return retryable; }
    public Duration retryAfter() { return retryAfter; }

    /** True while the grader is down or still waking up: worth trying again in a minute. */
    public boolean graderNotAnswering() { return NOT_ANSWERING.contains(code); }

    /** Text that is safe to show on the page. */
    public String userMessage() {
        return ErrorMessages.forCode(code);
    }
}
