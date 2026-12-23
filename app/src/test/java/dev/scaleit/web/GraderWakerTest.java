package dev.scaleit.web;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class GraderWakerTest {

    private final BlockingQueue<String> calls = new LinkedBlockingQueue<>();
    private final CountDownLatch graderAwake = new CountDownLatch(1);
    private Instant now = Instant.parse("2026-01-01T00:00:00Z");
    private HttpServer grader;
    private GraderWaker waker;

    @BeforeEach
    void sleepingGrader() throws Exception {
        grader = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        grader.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        grader.createContext("/", exchange -> {
            calls.add(exchange.getRequestMethod() + " " + exchange.getRequestURI());
            try {
                graderAwake.await(10, TimeUnit.SECONDS); // holds the request, like a host starting the service
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        grader.start();
        waker = new GraderWaker("http://127.0.0.1:" + grader.getAddress().getPort() + "/", new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return now; }
        });
    }

    @AfterEach
    void stop() {
        graderAwake.countDown();
        grader.stop(0);
    }

    @Test
    void callsHealthInTheBackgroundAtMostOncePerTenMinutes() throws Exception {
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> waker.wake(), "must not wait for the grader");
        assertEquals("GET /health", calls.poll(5, TimeUnit.SECONDS));

        now = now.plus(Duration.ofMinutes(9));
        waker.wake();
        assertNull(calls.poll(300, TimeUnit.MILLISECONDS), "too soon");

        now = now.plus(Duration.ofMinutes(1));
        waker.wake();
        assertEquals("GET /health", calls.poll(5, TimeUnit.SECONDS));
    }

    @Test
    void onlyABrowserOpeningAPageCounts() {
        assertTrue(GraderWaker.isPersonOpeningAPage(request("GET", "Sec-Fetch-Dest", "document")));
        assertTrue(GraderWaker.isPersonOpeningAPage(request("GET", "Accept", "text/html,application/xhtml+xml")));
        assertFalse(GraderWaker.isPersonOpeningAPage(request("GET", "Accept", "*/*")), "curl or an uptime check");
        assertFalse(GraderWaker.isPersonOpeningAPage(request("HEAD", "Accept", "text/html")));
        MockHttpServletRequest poll = request("GET", "Accept", "text/html");
        poll.addHeader("HX-Request", "true");
        assertFalse(GraderWaker.isPersonOpeningAPage(poll));
    }

    private static MockHttpServletRequest request(String method, String header, String value) {
        MockHttpServletRequest r = new MockHttpServletRequest(method, "/problems");
        r.addHeader(header, value);
        return r;
    }
}
