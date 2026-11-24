package dev.scaleit.jobs;

import dev.scaleit.grading.AttemptSubmittedEvent;
import dev.scaleit.grading.GraderProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Pulls jobs from the queue and runs them, never more than grader.max-concurrency at a time
 * (a bulkhead). It only claims as many jobs as it has free slots, so the rest wait in the table,
 * where they are durable and visible, instead of piling up in memory.
 *
 * Safe with several app instances: SKIP LOCKED means two pollers never claim the same job,
 * so no leader election or distributed lock is needed.
 */
@Component
public class JobPoller {

    private static final Logger log = LoggerFactory.getLogger(JobPoller.class);

    private final JobQueue queue;
    private final JobRunner runner;
    private final GraderProperties props;
    private final Semaphore slots;
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private volatile boolean running = true;

    public JobPoller(JobQueue queue, JobRunner runner, GraderProperties props) {
        this.queue = queue;
        this.runner = runner;
        this.props = props;
        this.slots = new Semaphore(props.maxConcurrency());
    }

    @Scheduled(fixedDelayString = "${grader.poll-interval}", initialDelayString = "${grader.poll-initial-delay:PT2S}")
    public void tick() {
        poll();
    }

    /** A new job was committed: look now rather than waiting for the next tick. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSubmitted(AttemptSubmittedEvent event) {
        if (running) {
            workers.execute(this::poll);
        }
    }

    synchronized void poll() {
        int free = slots.availablePermits();
        if (!running || free == 0) {
            return;
        }
        List<ClaimedJob> jobs;
        try {
            jobs = queue.claim(free, props.lease());
        } catch (RuntimeException e) {
            log.warn("Could not poll the job queue (database down?): {}", e.getMessage());
            return;
        }
        for (ClaimedJob job : jobs) {
            slots.acquireUninterruptibly(); // never blocks: only this synchronized method acquires
            workers.execute(() -> {
                try {
                    runner.run(job);
                } finally {
                    slots.release();
                }
            });
        }
    }

    /**
     * Graceful shutdown: stop claiming, give running jobs a few seconds to finish. Anything still
     * running keeps its lease until it expires, then another instance (or this one after restart)
     * reclaims it. A restart never loses work; at worst it repeats one call.
     */
    @PreDestroy
    void shutdown() throws InterruptedException {
        running = false;
        workers.shutdown();
        if (!workers.awaitTermination(10, TimeUnit.SECONDS)) {
            log.warn("Shutting down with grading jobs still running; their leases will expire and they will be retried");
            workers.shutdownNow();
        }
    }
}
