package dev.scaleit.config;

import dev.scaleit.grading.GraderProperties;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

/**
 * Shows up in /actuator/health as "grader". Uses its own short timeouts: a health check must
 * answer fast, even (especially) when the thing it checks is hanging.
 */
@Component("grader")
public class GraderHealthIndicator implements HealthIndicator {

    private final RestClient client;

    public GraderHealthIndicator(RestClient.Builder builder, GraderProperties props) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(1))
                        .version(HttpClient.Version.HTTP_1_1) // same as GraderConfig: uvicorn is HTTP/1.1 only
                        .build());
        factory.setReadTimeout(Duration.ofSeconds(2));
        this.client = builder.baseUrl(props.baseUrl()).requestFactory(factory).build();
    }

    @Override
    public Health health() {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> body = client.get().uri("/health").retrieve().body(Map.class);
            return Health.up().withDetails(body == null ? Map.of() : body).build();
        } catch (Exception e) {
            // UNKNOWN, not DOWN: a sleeping or restarting grader must not make this app unhealthy
            // (UP outranks UNKNOWN, so the overall status stays UP). Jobs wait and retry.
            return Health.unknown().withDetail("error", e.getClass().getSimpleName()).build();
        }
    }
}
