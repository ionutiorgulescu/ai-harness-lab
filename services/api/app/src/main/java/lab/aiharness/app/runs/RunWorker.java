package lab.aiharness.app.runs;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lab.aiharness.app.config.WorkerProperties;
import lab.aiharness.app.runs.RunQueue.Job;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * The background workers (ADR 0013): {@code harness.worker.concurrency} virtual threads, each
 * claiming a due job, doing one piece of its run, and looking again. Like a BullMQ worker: started
 * with the application, and on shutdown it stops taking jobs and lets the pieces in hand finish
 * (for up to {@code shutdown-grace}; after that their leases run out and another process resumes
 * them).
 */
@Component
class RunWorker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(RunWorker.class);

    private final RunService runs;
    private final RunQueue queue;
    private final WorkerProperties properties;
    /** This process, in the job table's locked_by: its pid and a random part, unique per start. */
    private final String name =
            ProcessHandle.current().pid() + "-" + UUID.randomUUID().toString().substring(0, 8);

    private final List<Thread> threads = new ArrayList<>();
    private volatile boolean running;

    RunWorker(RunService runs, RunQueue queue, WorkerProperties properties) {
        this.runs = runs;
        this.queue = queue;
        this.properties = properties;
    }

    @Override
    public synchronized void start() {
        if (!properties.enabled() || running) {
            return;
        }
        running = true;
        for (int i = 1; i <= properties.concurrency(); i++) {
            String id = name + "/" + i;
            threads.add(Thread.ofVirtual().name("run-worker-" + i).start(() -> work(id)));
        }
        log.info("{} run workers started ({})", properties.concurrency(), name);
    }

    private void work(String id) {
        while (running) {
            try {
                Optional<Job> job = queue.claim(id, properties.lease());
                if (job.isPresent()) {
                    runs.work(job.get(), id);
                } else {
                    Thread.sleep(properties.pollInterval());
                }
            } catch (InterruptedException e) {
                return;
            } catch (RuntimeException e) {
                // The database is down, most likely. Keep going: it may come back.
                log.error("Run worker {}: {}", id, e.toString());
                try {
                    Thread.sleep(properties.pollInterval());
                } catch (InterruptedException interrupted) {
                    return;
                }
            }
        }
    }

    @Override
    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false; // idle workers notice within a poll interval; busy ones after their piece
        long deadline = System.nanoTime() + properties.shutdownGrace().toNanos();
        for (Thread thread : threads) {
            try {
                long left = deadline - System.nanoTime();
                if (left <= 0 || !thread.join(Duration.ofNanos(left))) {
                    thread.interrupt(); // its job's lease runs out; another process picks the run up
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        threads.clear();
        log.info("Run workers stopped ({})", name);
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
