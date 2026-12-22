package dev.scaleit.grading;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.UnknownContentTypeException;

import java.time.Duration;

/**
 * HTTP client for the Python grader. Its job is to turn every failure into a GraderException
 * with a code and a retryable flag, so the job queue can decide: retry later, or give up.
 */
@Component
public class GraderClient {

    private final RestClient restClient;
    private final GraderProperties props;
    private final ObjectMapper mapper;

    public GraderClient(@Qualifier("graderRestClient") RestClient restClient, GraderProperties props,
                        ObjectMapper mapper) {
        this.restClient = restClient;
        this.props = props;
        this.mapper = mapper;
    }

    public GraderResponses.Grade grade(GradeRequest request, String requestId) {
        return post("/grade", request, GraderResponses.Grade.class, requestId);
    }

    public GraderResponses.Improve improve(ImproveRequest request, String requestId) {
        return post("/improve", request, GraderResponses.Improve.class, requestId);
    }

    public GraderResponses.Draft draftProblem(DraftProblemRequest request, String requestId) {
        return post("/draft-problem", request, GraderResponses.Draft.class, requestId);
    }

    private <T> T post(String path, Object body, Class<T> type, String requestId) {
        try {
            T result = restClient.post()
                    .uri(path)
                    .header("X-Request-Id", requestId)
                    // Deadline propagation: Python works within this budget and stops when it runs out.
                    .header("X-Timeout-Ms", String.valueOf(props.requestTimeout().toMillis()))
                    .body(body)
                    .retrieve()
                    .body(type);
            if (result == null) {
                throw new GraderException("INVALID_RESPONSE", true, "Grader returned an empty body");
            }
            return result;
        } catch (RestClientResponseException e) {
            throw fromResponse(e);
        } catch (ResourceAccessException e) {
            // Connection refused, connect timeout, read timeout: the grader may be restarting. Try again later.
            throw new GraderException("GRADER_UNREACHABLE", true, "Grader unreachable: " + e.getMessage(), e);
        } catch (RestClientException e) {
            if (e instanceof UnknownContentTypeException u && u.getContentType() != null
                    && u.getContentType().isCompatibleWith(MediaType.TEXT_HTML)) {
                // The grader never sends HTML: this is its host's "starting up" page.
                throw new GraderException("GRADER_UNREACHABLE", true, "Grader host answered with an HTML page", e);
            }
            throw new GraderException("INVALID_RESPONSE", true, "Grader returned unparseable JSON: " + e.getMessage(), e);
        }
    }

    GraderException fromResponse(RestClientResponseException e) {
        int status = e.getStatusCode().value();
        GraderResponses.Error err = parseError(e.getResponseBodyAsString());
        if (err != null && err.code() != null) {
            boolean retryable = err.retryable() != null ? err.retryable() : status == 429 || status >= 500;
            Duration retryAfter = err.retryAfterS() != null
                    ? Duration.ofMillis((long) (err.retryAfterS() * 1000))
                    : retryAfterHeader(e.getResponseHeaders());
            return new GraderException(err.code(), retryable, retryAfter,
                    "Grader " + status + " " + err.code() + ": " + err.message());
        }
        // No contract body (e.g. a proxy error page): fall back to the HTTP status.
        boolean retryable = status == 429 || status >= 500;
        return new GraderException("GRADER_HTTP_" + status, retryable, retryAfterHeader(e.getResponseHeaders()),
                "Grader responded " + status);
    }

    private GraderResponses.Error parseError(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return mapper.readValue(body, GraderResponses.Error.class);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Duration retryAfterHeader(HttpHeaders headers) {
        String value = headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (value == null) {
            return null;
        }
        try {
            return Duration.ofSeconds(Long.parseLong(value.trim()));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
