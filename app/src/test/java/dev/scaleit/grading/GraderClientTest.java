package dev.scaleit.grading;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.RestClientResponseException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class GraderClientTest {

    private final GraderClient client = new GraderClient(null, null, new ObjectMapper());

    private static RestClientResponseException response(int status, String body, HttpHeaders headers) {
        return new RestClientResponseException("x", HttpStatusCode.valueOf(status), "x", headers,
                body.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
    }

    @Test
    void usesTheContractErrorBody() {
        GraderException e = client.fromResponse(response(503,
                "{\"code\":\"UPSTREAM_RATE_LIMITED\",\"message\":\"429\",\"retryable\":true,\"retry_after_s\":12.5}",
                new HttpHeaders()));
        assertEquals("UPSTREAM_RATE_LIMITED", e.code());
        assertTrue(e.retryable());
        assertEquals(Duration.ofMillis(12_500), e.retryAfter());
    }

    @Test
    void permanentErrorsAreNotRetried() {
        GraderException e = client.fromResponse(response(401,
                "{\"code\":\"INVALID_TOKEN\",\"message\":\"bad\",\"retryable\":false}", new HttpHeaders()));
        assertFalse(e.retryable());
    }

    @Test
    void fallsBackToStatusWhenBodyIsNotContractJson() {
        HttpHeaders h = new HttpHeaders();
        h.add(HttpHeaders.RETRY_AFTER, "30");
        GraderException e = client.fromResponse(response(502, "<html>Bad Gateway</html>", h));
        assertEquals("GRADER_HTTP_502", e.code());
        assertTrue(e.retryable());
        assertEquals(Duration.ofSeconds(30), e.retryAfter());
        assertFalse(client.fromResponse(response(400, "", new HttpHeaders())).retryable());
    }

    @Test
    void userMessagesNeverLeakInternals() {
        GraderException e = new GraderException("GRADER_UNREACHABLE", true, "I/O error on POST http://127.0.0.1:8000/grade");
        assertFalse(e.userMessage().contains("127.0.0.1"));
    }
}
