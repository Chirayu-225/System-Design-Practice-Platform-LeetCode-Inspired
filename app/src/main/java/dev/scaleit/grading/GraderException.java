package dev.scaleit.grading;

import java.time.Duration;

/**
 * Anything that went wrong talking to, or trusting, the grader.
 * The code and the retryable flag decide what the job queue does next; the message is for logs only.
 */
public class GraderException extends RuntimeException {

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

    /** Text that is safe to show on the page. */
    public String userMessage() {
        return ErrorMessages.forCode(code);
    }
}
