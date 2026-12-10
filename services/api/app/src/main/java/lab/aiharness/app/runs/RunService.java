package lab.aiharness.app.runs;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lab.aiharness.app.config.WorkerProperties;
import lab.aiharness.app.marketdata.MarketQueries;
import lab.aiharness.app.runs.RunQueue.Job;
import lab.aiharness.app.runs.RunStore.StoredRun;
import lab.aiharness.core.gateway.ModelOptions;
import lab.aiharness.core.loop.AgentLoop;
import lab.aiharness.core.loop.RunRequest;
import lab.aiharness.core.loop.RunState;
import lab.aiharness.core.prompt.SystemPrompt;
import lab.aiharness.core.tool.Toolbox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The research agent's runs. {@link #submit} stores a new run and queues its first piece of
 * work; {@link RunWorker} picks pieces up and calls {@link #work}, which does one piece (a model
 * call or a tool call) and saves it, with its events and the run's next job, in one transaction
 * (ADR 0013). A run therefore survives a restart: whatever was saved is never done again.
 */
@Service
public class RunService {

    private static final Logger log = LoggerFactory.getLogger(RunService.class);

    /** Cancelling races a worker saving a piece; after this many lost races, give up. */
    private static final int CANCEL_TRIES = 5;

    private final AgentLoop loop;
    private final SystemPrompt prompt;
    private final Toolbox tools;
    private final MarketQueries market;
    private final RunStore store;
    private final RunQueue queue;
    private final TransactionTemplate transaction;
    private final WorkerProperties worker;
    private final InstantSource clock;

    RunService(
            AgentLoop loop,
            SystemPrompt prompt,
            Toolbox tools,
            MarketQueries market,
            RunStore store,
            RunQueue queue,
            TransactionTemplate transaction,
            WorkerProperties worker,
            InstantSource clock) {
        this.loop = loop;
        this.prompt = prompt;
        this.tools = tools;
        this.market = market;
        this.store = store;
        this.queue = queue;
        this.transaction = transaction;
        this.worker = worker;
        this.clock = clock;
    }

    /** Stores a new run, queued: a worker takes it from here. */
    public StoredRun submit(String question) {
        SystemPrompt filled = prompt();
        RunState state = loop.start(request(filled, question));
        StoredRun run = transaction.execute(tx -> {
            StoredRun created = store.create(
                    UUID.randomUUID(),
                    question,
                    filled.id(),
                    RunStatus.QUEUED,
                    state,
                    clock.instant(),
                    List.of(RunEvents.created(filled.id(), tools.specs().size())));
            queue.enqueue(created.id());
            return created;
        });
        // The question is user text: logged by length only, like every prompt (no content in logs).
        log.info(
                "Run {} queued: prompt {}, {} tools, question of {} characters",
                run.id(),
                filled.id(),
                tools.specs().size(),
                question.length());
        return run;
    }

    /** The run as saved, if there is one with this id. */
    public Optional<StoredRun> find(UUID id) {
        return store.find(id);
    }

    public List<RunStore.RunEvent> events(UUID id) {
        return store.events(id);
    }

    /**
     * Cancels a run that hasn't finished. A piece in progress finishes, but its result is
     * dropped: its save finds the run changed and is refused.
     *
     * @return the cancelled run, or empty if there is no run with this id
     * @throws RunFinishedException if the run had already finished
     */
    public Optional<StoredRun> cancel(UUID id) {
        for (int tries = 1; ; tries++) {
            Optional<StoredRun> found = store.find(id);
            if (found.isEmpty()) {
                return found;
            }
            StoredRun run = found.get();
            if (run.status().isFinal()) {
                throw new RunFinishedException(run);
            }
            try {
                StoredRun cancelled = transaction.execute(tx -> {
                    StoredRun saved = store.save(
                            run, RunStatus.CANCELLED, run.state(), clock.instant(), List.of(RunEvents.cancelled()));
                    queue.remove(id);
                    return saved;
                });
                log.info("Run {} cancelled", id);
                return Optional.of(cancelled);
            } catch (StaleRunException e) {
                if (tries == CANCEL_TRIES) {
                    throw e;
                }
                // A worker saved a piece in between: look again at the new version.
            }
        }
    }

    /**
     * Does one piece of a claimed job's run and saves it, with the run's next job, in one
     * transaction. A piece that throws is handed back to be tried again later; after
     * {@code harness.worker.max-attempts} tries the run is failed.
     */
    void work(Job job, String workerId) {
        Optional<StoredRun> found = store.find(job.runId());
        if (found.isEmpty() || found.get().status().isFinal()) {
            queue.remove(job.runId()); // nothing left to do: a leftover job
            return;
        }
        StoredRun run = found.get();
        if (job.attempt() > worker.maxAttempts()) {
            giveUp(run, job.attempt() - 1); // the earlier tries' workers died before saving
            return;
        }
        Instant started = clock.instant();
        RunState next;
        Heartbeat heartbeat = Heartbeat.start(queue, job.runId(), workerId, worker);
        try {
            next = loop.advance(request(prompt(), run.question()), run.state());
        } catch (RuntimeException e) {
            failed(run, job, workerId, e);
            return;
        } finally {
            heartbeat.stop();
        }
        Instant now = clock.instant();
        try {
            StoredRun saved = transaction.execute(tx -> {
                StoredRun s = store.save(
                        run,
                        RunEvents.status(next),
                        next,
                        now,
                        RunEvents.between(run.state(), next, Duration.between(started, now)));
                if (next.finished()) {
                    queue.remove(job.runId());
                } else {
                    queue.next(job.runId());
                }
                return s;
            });
            if (next.finished()) {
                log.info(
                        "Run {} {} after {} model calls, {} tokens",
                        saved.id(),
                        saved.status().value(),
                        next.steps().size(),
                        next.usage().totalTokens());
            }
        } catch (StaleRunException e) {
            // Cancelled meanwhile, or another worker took the job after this one's lease ran out.
            log.info("Run {} changed while this piece ran; its result is dropped", run.id());
        } catch (RuntimeException e) {
            failed(run, job, workerId, e);
        }
    }

    /** This try failed: try again later, or, if it was the last try, fail the run. */
    private void failed(StoredRun run, Job job, String workerId, RuntimeException e) {
        if (job.attempt() >= worker.maxAttempts()) {
            log.warn("Run {}: piece failed on its last try", run.id(), e);
            giveUp(run, job.attempt());
            return;
        }
        Duration backoff = worker.retryBackoff().multipliedBy(job.attempt());
        log.warn(
                "Run {}: piece failed on try {} of {}; trying again in {}",
                job.runId(),
                job.attempt(),
                worker.maxAttempts(),
                backoff,
                e);
        queue.retryLater(job.runId(), workerId, backoff);
    }

    private void giveUp(StoredRun run, int attempts) {
        log.error("Run {} failed: its next piece failed {} times", run.id(), attempts);
        try {
            transaction.executeWithoutResult(tx -> {
                store.save(run, RunStatus.FAILED, run.state(), clock.instant(), List.of(RunEvents.gaveUp(attempts)));
                queue.remove(run.id());
            });
        } catch (StaleRunException e) {
            log.info("Run {} changed meanwhile; not marked failed", run.id());
        }
    }

    /**
     * A run's request. Only {@link AgentLoop#start} reads the prompt's text (it becomes the first
     * message, saved with the state); later pieces use the toolbox and options, so rebuilding the
     * prompt on another day doesn't change a run in progress.
     */
    private RunRequest request(SystemPrompt filled, String question) {
        return new RunRequest(filled, question, tools, null, ModelOptions.DEFAULTS);
    }

    /**
     * The prompt with this run's context. A model's idea of "now" comes from its training, so
     * without today's date it treats recent years as the future and won't look them up.
     */
    SystemPrompt prompt() {
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        String data = market.dataCoverage()
                .map(c -> "The market data covers " + c.first() + " to " + c.last() + " (a snapshot taken "
                        + c.fetchedAt().withOffsetSameInstant(ZoneOffset.UTC).toLocalDate() + ").")
                .orElse("No market data has been imported yet: the market tools will find nothing.");
        return prompt.fill(Map.of("today", today.toString(), "market_data", data));
    }

    /** Extends a job's lease in the background while a piece runs, so a slow model call keeps it. */
    private static final class Heartbeat {
        private final Thread thread;

        private Heartbeat(Thread thread) {
            this.thread = thread;
        }

        static Heartbeat start(RunQueue queue, UUID runId, String workerId, WorkerProperties worker) {
            return new Heartbeat(Thread.ofVirtual().name("heartbeat-" + runId).start(() -> {
                try {
                    while (true) {
                        Thread.sleep(worker.heartbeat());
                        if (!queue.extend(runId, workerId, worker.lease())) {
                            log.warn("Run {}: lost the job's lease; another worker may have it", runId);
                            return;
                        }
                    }
                } catch (InterruptedException e) {
                    // The piece is done.
                } catch (RuntimeException e) {
                    log.warn("Run {}: heartbeat failed; the lease will run out", runId, e);
                }
            }));
        }

        void stop() {
            thread.interrupt();
            try {
                thread.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
