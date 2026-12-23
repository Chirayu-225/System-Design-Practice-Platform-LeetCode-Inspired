package dev.scaleit.web;

import dev.scaleit.grading.GraderProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A free host puts the grader to sleep, and waking it takes about a minute. So when a person opens a page,
 * ask it for /health in the background: by the time they submit an answer it is usually up.
 * At most one call per 10 minutes, whether or not it worked, and never on a schedule: with nobody on the
 * site the grader is left to sleep. Health checks (/actuator) don't pass through MVC interceptors.
 */
@Component
public class GraderWaker implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(GraderWaker.class);
    static final Duration AT_MOST_EVERY = Duration.ofMinutes(10);
    /** Long enough for a host that holds the request until the service is up. */
    private static final Duration WAIT = Duration.ofSeconds(90);

    private final URI health;
    private final Clock clock;
    private final AtomicReference<Instant> last = new AtomicReference<>(Instant.EPOCH);
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1) // same as GraderConfig: uvicorn is HTTP/1.1 only
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @Autowired
    public GraderWaker(GraderProperties props) {
        this(props.baseUrl(), Clock.systemUTC());
    }

    GraderWaker(String graderUrl, Clock clock) {
        this.health = URI.create(graderUrl.replaceAll("/+$", "") + "/health");
        this.clock = clock;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (handler instanceof HandlerMethod && isPersonOpeningAPage(request)) {
            wake();
        }
        return true;
    }

    /** A browser loading a page: not a fragment poll, a script, or an uptime check. */
    static boolean isPersonOpeningAPage(HttpServletRequest request) {
        if (!"GET".equals(request.getMethod()) || request.getHeader("HX-Request") != null) {
            return false;
        }
        String dest = request.getHeader("Sec-Fetch-Dest");
        String accept = request.getHeader("Accept");
        return dest != null ? dest.equals("document") : accept != null && accept.contains(MediaType.TEXT_HTML_VALUE);
    }

    /** Returns at once; the call itself runs in the background. */
    void wake() {
        Instant now = clock.instant();
        Instant previous = last.get();
        if (previous.plus(AT_MOST_EVERY).isAfter(now) || !last.compareAndSet(previous, now)) {
            return;
        }
        http.sendAsync(HttpRequest.newBuilder(health).timeout(WAIT).GET().build(), HttpResponse.BodyHandlers.discarding())
                .whenComplete((r, e) -> log.debug("Woke the grader: {}", e != null ? e.toString() : r.statusCode()));
    }
}
