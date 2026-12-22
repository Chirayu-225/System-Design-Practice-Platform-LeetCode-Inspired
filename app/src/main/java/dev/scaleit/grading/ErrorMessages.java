package dev.scaleit.grading;

import java.util.Map;

/**
 * Maps internal error codes to text a user can see. Internal details (URLs, stack traces, provider
 * responses) stay in the logs, where the correlation id links them to the attempt.
 */
public final class ErrorMessages {

    private static final String RETRY_LATER = "The grading service is unavailable right now. Please resubmit in a few minutes.";
    private static final String BAD_OUTPUT = "The AI returned an unusable grade. Please resubmit.";
    private static final String MISCONFIGURED = "Grading is misconfigured. Check the grader logs and the .env file.";

    private static final Map<String, String> MESSAGES = Map.ofEntries(
            Map.entry("UPSTREAM_RATE_LIMITED", "The AI service's usage limit was reached. Please resubmit in a few minutes."),
            Map.entry("UPSTREAM_UNAVAILABLE", RETRY_LATER),
            Map.entry("GRADER_UNREACHABLE", RETRY_LATER),
            Map.entry("GRADER_HTTP_429", RETRY_LATER),
            Map.entry("GRADER_HTTP_502", RETRY_LATER),
            Map.entry("GRADER_HTTP_503", RETRY_LATER),
            Map.entry("GRADER_HTTP_504", RETRY_LATER),
            Map.entry("DEADLINE_EXCEEDED", "Grading took too long. Please resubmit."),
            Map.entry("INVALID_MODEL_OUTPUT", BAD_OUTPUT),
            Map.entry("INVALID_GRADE", BAD_OUTPUT),
            Map.entry("INVALID_RESPONSE", BAD_OUTPUT),
            Map.entry("PROVIDER_CONFIG", "The AI service rejected the request. Check the API key settings in .env."),
            Map.entry("INVALID_TOKEN", MISCONFIGURED),
            Map.entry("CONTRACT_MISMATCH", MISCONFIGURED),
            Map.entry("INVALID_REQUEST", MISCONFIGURED),
            Map.entry("RETRIES_EXHAUSTED", "Grading kept failing after several retries. Please resubmit later."));

    private ErrorMessages() {
    }

    public static String forCode(String code) {
        return MESSAGES.getOrDefault(code, "Something went wrong while grading. Please resubmit.");
    }
}
