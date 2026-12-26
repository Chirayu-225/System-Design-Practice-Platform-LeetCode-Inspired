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

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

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
    /** Jobs this instance has claimed and not finished: released on shutdown if they overrun the grace period. */
    private final Set<ClaimedJob> inFlight = ConcurrentHashMap.newKeySet();
    private final Duration shutdownGrace;
    private volatile boolean running = true;
    /**
     * One poll at a time. A ReentrantLock, not "synchronized": on Java 21 a virtual thread that waits inside
     * "synchronized" (here: for a database connection) keeps its carrier thread, and with one CPU there is only one.
     */
    private final ReentrantLock polling = new ReentrantLock();

    @org.springframework.beans.factory.annotation.Autowired
    public JobPoller(JobQueue queue, JobRunner runner, GraderProperties props) {
        this(queue, runner, props, Duration.ofSeconds(10));
    }

    JobPoller(JobQueue queue, JobRunner runner, GraderProperties props, Duration shutdownGrace) {
        this.queue = queue;
        this.runner = runner;
        this.props = props;
        this.shutdownGrace = shutdownGrace;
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
            try {
                workers.execute(this::poll);
            } catch (RejectedExecutionException e) {
                // shutting down: the next start's first poll will find the job
            }
        }
    }

    void poll() {
        polling.lock();
        try {
            claimAndStart();
        } finally {
            polling.unlock();
        }
    }

    private void claimAndStart() {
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
            slots.acquireUninterruptibly(); // never blocks: only this method acquires, one poll at a time
            inFlight.add(job);
            try {
                workers.execute(() -> {
                    try {
                        runner.run(job);
                    } finally {
                        inFlight.remove(job);
                        slots.release();
                    }
                });
            } catch (RejectedExecutionException e) {
                // Shutting down: hand the job straight back instead of leaving it RUNNING until its lease expires.
                inFlight.remove(job);
                slots.release();
                queue.release(job);
            }
        }
    }

    /**
     * Graceful shutdown: stop claiming, give running jobs a grace period to finish. Any job still
     * running after that is handed back to the queue (lease released, try refunded) so the next start
     * grades it at once instead of waiting out the lease. If a worker is stuck in a slow call anyway,
     * its late result is discarded: every write back is fenced by the lease token. A crash (kill -9)
     * can't release anything; there the lease expires and the job is reclaimed.
     */
    @PreDestroy
    void shutdown() throws InterruptedException {
        polling.lock(); // wait out a poll() that is mid-claim, so no job is claimed after this point
        try {
            running = false;
        } finally {
            polling.unlock();
        }
        workers.shutdown();
        if (workers.awaitTermination(shutdownGrace.toMillis(), TimeUnit.MILLISECONDS)) {
            return;
        }
        log.warn("Shutting down with {} grading job(s) still running; releasing them for the next start", inFlight.size());
        for (ClaimedJob job : inFlight) {
            try {
                queue.release(job);
            } catch (RuntimeException e) {
                log.warn("Could not release job {} (it will be reclaimed when its lease expires): {}", job.id(), e.getMessage());
            }
        }
        workers.shutdownNow();
        workers.awaitTermination(2, TimeUnit.SECONDS);
    }
}
