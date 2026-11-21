package dev.scaleit.jobs;

import dev.scaleit.domain.Attempt;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Metrics behind the SLOs in application.yml. View them at /actuator/metrics/<name>, e.g.
 * /actuator/metrics/scaleit.grade.latency or /actuator/metrics/scaleit.job.failures?tag=code:UPSTREAM_RATE_LIMITED
 */
@Component
public class GradingMetrics {

    private final MeterRegistry registry;

    public GradingMetrics(MeterRegistry registry, JobQueue queue) {
        this.registry = registry;
        Gauge.builder("scaleit.jobs.open", queue, JobQueue::countOpen)
                .description("Grading jobs queued or running (queue depth)").register(registry);
        Gauge.builder("scaleit.jobs.dead", queue, JobQueue::countDead)
                .description("Jobs that exhausted their retries").register(registry);
    }

    /** One job execution: outcome is success, retry, dead, or lease_lost. */
    public void jobFinished(JobKind kind, String outcome, Duration took) {
        Timer.builder("scaleit.job.duration").tag("kind", kind.name()).tag("outcome", outcome)
                .register(registry).record(took);
    }

    public void jobFailed(JobKind kind, String code) {
        Counter.builder("scaleit.job.failures").tag("kind", kind.name()).tag("code", code)
                .register(registry).increment();
    }

    /** The user-facing SLO metric: from submit to score on screen. */
    public void attemptGraded(Attempt attempt) {
        Timer.builder("scaleit.grade.latency").description("Submit to GRADED, end to end")
                .register(registry).record(Duration.between(attempt.getCreatedAt(), attempt.getGradedAt()));
    }

    public void attemptFailed() {
        Counter.builder("scaleit.attempts.failed").register(registry).increment();
    }

    public void tokens(int in, int out, String model) {
        String m = model == null ? "unknown" : model;
        Counter.builder("scaleit.llm.tokens").tag("direction", "in").tag("model", m).register(registry).increment(in);
        Counter.builder("scaleit.llm.tokens").tag("direction", "out").tag("model", m).register(registry).increment(out);
    }
}
