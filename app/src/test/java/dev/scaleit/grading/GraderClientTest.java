package dev.scaleit.grading;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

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

    /** A sleeping host can answer 200 with its own "starting" page: that is "not there yet", not a bad grade. */
    @Test
    void anHtmlPageInsteadOfAGradeMeansTheGraderIsNotUpYet() throws Exception {
        HttpServer host = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        host.createContext("/", exchange -> {
            byte[] page = "<html>Service waking up</html>".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, page.length);
            exchange.getResponseBody().write(page);
            exchange.close();
        });
        host.start();
        try {
            RestClient rest = RestClient.builder()
                    .baseUrl("http://127.0.0.1:" + host.getAddress().getPort())
                    .requestFactory(new SimpleClientHttpRequestFactory())
                    .build();
            GraderProperties props = new GraderProperties("unused", "a-strong-random-token-123", Duration.ofSeconds(1),
                    Duration.ofSeconds(1), Duration.ofSeconds(3), Duration.ofSeconds(13), 1, 1,
                    Duration.ZERO, Duration.ZERO, Duration.ofSeconds(1), Duration.ZERO);
            GraderClient real = new GraderClient(rest, props, new ObjectMapper());

            GraderException e = assertThrows(GraderException.class,
                    () -> real.draftProblem(
                    new DraftProblemRequest("SDE", "LEARNER", "queues", List.of(), List.of()), "test"));
            assertEquals("GRADER_UNREACHABLE", e.code());
            assertTrue(e.retryable());
        } finally {
            host.stop(0);
        }
    }

    @Test
    void userMessagesNeverLeakInternals() {
        GraderException e = new GraderException("GRADER_UNREACHABLE", true, "I/O error on POST http://127.0.0.1:8000/grade");
        assertFalse(e.userMessage().contains("127.0.0.1"));
    }
}
