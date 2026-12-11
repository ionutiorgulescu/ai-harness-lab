package lab.aiharness.app.runs;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lab.aiharness.app.config.WorkerProperties;
import lab.aiharness.app.marketdata.LiveMarketData;
import lab.aiharness.app.marketdata.MarketQueries;
import lab.aiharness.app.runs.RunQueue.Job;
import lab.aiharness.app.runs.RunStore.IdempotencyKey;
import lab.aiharness.app.runs.RunStore.StoredRun;
import lab.aiharness.core.gateway.ModelOptions;
import lab.aiharness.core.loop.AgentLoop;
import lab.aiharness.core.loop.NextPiece;
import lab.aiharness.core.loop.PendingApproval;
import lab.aiharness.core.loop.RunRequest;
import lab.aiharness.core.loop.RunState;
import lab.aiharness.core.prompt.SystemPrompt;
import lab.aiharness.core.tool.Toolbox;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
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
    private final LiveMarketData live;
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
            LiveMarketData live,
            RunStore store,
            RunQueue queue,
            TransactionTemplate transaction,
            WorkerProperties worker,
            InstantSource clock) {
        this.loop = loop;
        this.prompt = prompt;
        this.tools = tools;
        this.market = market;
        this.live = live;
        this.store = store;
        this.queue = queue;
        this.transaction = transaction;
        this.worker = worker;
        this.clock = clock;
    }

    /** A submitted question's run, and whether it was already there (the same key sent again). */
    public record Submitted(StoredRun run, boolean replayed) {}

    /** Stores a new run, queued: a worker takes it from here. */
    public StoredRun submit(String question) {
        return create(question, null);
    }

    /**
     * Like {@link #submit(String)}, with the request's idempotency key: a key seen before returns
     * the run it started, instead of starting another (Stripe's {@code Idempotency-Key}).
     *
     * @throws KeyReusedException if the key was used before for a different question
     */
    public Submitted submit(String question, @Nullable String idempotencyKey) {
        if (idempotencyKey == null) {
            return new Submitted(create(question, null), false);
        }
        IdempotencyKey key = new IdempotencyKey(idempotencyKey, sha256(question));
        Optional<Submitted> earlier = replay(key);
        if (earlier.isPresent()) {
            return earlier.get();
        }
        try {
            return new Submitted(create(question, key), false);
        } catch (DuplicateKeyException e) {
            // The same key arrived twice at once, and the other request's insert won.
            return replay(key).orElseThrow(() -> e);
        }
    }

    private Optional<Submitted> replay(IdempotencyKey key) {
        return store.findByIdempotencyKey(key.key()).map(earlier -> {
            if (!earlier.requestHash().equals(key.requestHash())) {
                throw new KeyReusedException(key.key());
            }
            return new Submitted(store.find(earlier.id()).orElseThrow(), true);
        });
    }

    private StoredRun create(String question, @Nullable IdempotencyKey key) {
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
                    List.of(RunEvents.created(filled.id(), tools.specs().size())),
                    key);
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

    /** A page of the runs list, and where the next one starts (none after the last page). */
    public record RunPage(List<StoredRun> runs, @Nullable RunCursor next) {}

    /** Up to {@code limit} runs, newest first, after {@code after} (from the newest if null). */
    public RunPage page(int limit, @Nullable RunCursor after) {
        List<StoredRun> found = store.page(limit + 1, after); // one more says whether a next page exists
        if (found.size() <= limit) {
            return new RunPage(found, null);
        }
        List<StoredRun> runs = found.subList(0, limit);
        StoredRun last = runs.getLast();
        return new RunPage(List.copyOf(runs), new RunCursor(last.createdAt(), last.id()));
    }

    public List<RunStore.RunEvent> events(UUID id) {
        return store.events(id);
    }

    /**
     * Cancels a run that hasn't finished. A piece in progress finishes, but its result is
     * dropped: its save finds the run changed and is refused.
     *
     * @return the cancelled run, or empty if there is no run with this id
     * @throws FinishedException if the run had already finished
     */
    public Optional<StoredRun> cancel(UUID id) {
        for (int tries = 1; ; tries++) {
            Optional<StoredRun> found = store.find(id);
            if (found.isEmpty()) {
                return found;
            }
            StoredRun run = found.get();
            if (run.status().isFinal()) {
                throw new FinishedException(run);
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
            } catch (RunStore.StaleException e) {
                if (tries == CANCEL_TRIES) {
                    throw e;
                }
                // A worker saved a piece in between: look again at the new version.
            }
        }
    }

    /**
     * Takes a finished run off the runs list; its record stays (ADR 0019).
     *
     * @return the run as it was found, or empty if there is no run with this id
     * @throws NotFinishedException if the run is still going
     */
    public Optional<StoredRun> hide(UUID id) {
        Optional<StoredRun> found = store.find(id);
        if (found.isEmpty()) {
            return found;
        }
        if (!store.hide(id, clock.instant())) {
            throw new NotFinishedException(found.get());
        }
        log.info("Run {} hidden from the list", id);
        return found;
    }

    /**
     * Records a person's decision on the tool call a paused run waits for, and queues the run
     * again in the same transaction: a worker then runs the call or tells the model it was
     * declined. Nothing runs here.
     *
     * @param note what the person adds; the model reads it if the call is declined
     * @return the run, queued again, or empty if there is no run with this id
     * @throws NotAwaitingApprovalException if the run isn't waiting for a decision
     */
    public Optional<StoredRun> decide(UUID id, boolean approve, @Nullable String note) {
        Optional<StoredRun> found = store.find(id);
        if (found.isEmpty()) {
            return found;
        }
        StoredRun run = found.get();
        if (run.status() != RunStatus.AWAITING_APPROVAL) {
            throw new NotAwaitingApprovalException(run);
        }
        RunState decided = loop.decide(run.state(), approve, note);
        PendingApproval approval = Objects.requireNonNull(decided.approval());
        try {
            StoredRun queued = transaction.execute(tx -> {
                StoredRun saved = store.save(
                        run, RunStatus.QUEUED, decided, clock.instant(), List.of(RunEvents.decided(approval)));
                queue.enqueue(id);
                return saved;
            });
            log.info("Run {}: call {} {}", id, approval.callId(), approve ? "approved" : "declined");
            return Optional.of(queued);
        } catch (RunStore.StaleException e) {
            // Cancelled, or decided by someone else, in between.
            throw new NotAwaitingApprovalException(store.find(id).orElseThrow());
        }
    }

    /**
     * Does one piece of a claimed job's run and saves it, with the run's next job, in one
     * transaction. A piece that throws is handed back to be tried again later; after
     * {@code harness.worker.max-attempts} tries the run is failed.
     */
    void work(Job job, String workerId) {
        Optional<StoredRun> stored = store.find(job.runId());
        if (stored.isEmpty() || stored.get().status().isFinal()) {
            queue.remove(job.runId()); // nothing left to do: a leftover job
            return;
        }
        StoredRun found = stored.get();
        if (job.attempt() > worker.maxAttempts()) {
            giveUp(found, job.attempt() - 1); // the earlier tries' workers died before saving
            return;
        }
        RunRequest request =
                request(prompt(), found.question()).forRun(found.id().toString());
        StoredRun run;
        try {
            // A call that waits for a person, or is refused, doesn't start: nothing to announce.
            run = loop.startsWorkNext(request, found.state()) ? announce(found, job, workerId) : found;
        } catch (RunStore.StaleException e) {
            log.info("Run {} changed before its next piece started; the piece is skipped", found.id());
            return;
        }
        Instant started = clock.instant();
        RunState next;
        Heartbeat heartbeat = Heartbeat.start(queue, job.runId(), workerId, worker);
        try {
            next = loop.advance(request, run.state());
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
                if (next.finished() || next.awaitingApproval()) {
                    queue.remove(job.runId()); // a paused run gets a job again once a person decides
                } else {
                    queue.next(job.runId());
                }
                return s;
            });
            if (next.awaitingApproval()) {
                log.info("Run {} paused: a tool call waits for approval", saved.id());
            }
            if (next.finished()) {
                log.info(
                        "Run {} {} after {} model calls, {} tokens",
                        saved.id(),
                        saved.status().value(),
                        next.steps().size(),
                        next.usage().totalTokens());
            }
        } catch (RunStore.StaleException e) {
            // Cancelled meanwhile, or another worker took the job after this one's lease ran out.
            log.info("Run {} changed while this piece ran; its result is dropped", run.id());
        } catch (RuntimeException e) {
            failed(run, job, workerId, e);
        }
    }

    /**
     * Saves which piece is about to run, by which worker, on which try ({@code model.started} or
     * {@code tool.started}), so watchers see the work while it happens, not only after. The run
     * becomes {@code running}. Returns the run as saved: the piece's own save checks that version.
     *
     * @throws RunStore.StaleException if the run changed since it was read (cancelled, say)
     */
    private StoredRun announce(StoredRun run, Job job, String workerId) {
        return store.save(
                run,
                RunStatus.RUNNING,
                run.state(),
                clock.instant(),
                List.of(RunEvents.started(NextPiece.of(run.state()), workerId, job.attempt())));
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
        } catch (RunStore.StaleException e) {
            log.info("Run {} changed meanwhile; not marked failed", run.id());
        }
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java runtime has SHA-256", e);
        }
    }

    /**
     * A run's request. Only {@link AgentLoop#start} reads the prompt's text (it becomes the first
     * message, saved with the state); later pieces use the toolbox and options, so rebuilding the
     * prompt on another day doesn't change a run in progress.
     */
    private RunRequest request(SystemPrompt filled, String question) {
        return new RunRequest(filled, question, tools, null, ModelOptions.DEFAULTS, null);
    }

    /**
     * The prompt with this run's context. A model's idea of "now" comes from its training, so
     * without today's date it treats recent years as the future and won't look them up.
     */
    SystemPrompt prompt() {
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        String data = live.live() ? liveData() : storedData();
        return prompt.fill(Map.of("today", today.toString(), "market_data", data));
    }

    /**
     * Live (ADR 0020), each ticker is refreshed when it is used, so the data has no single end
     * date to give: naming the oldest one would make the model stop recent periods there.
     */
    private String liveData() {
        String start =
                market.dataCoverage().map(c -> " and starts on " + c.first()).orElse("");
        return "Market data comes from Yahoo Finance" + start + ". A US ticker is fetched, or refreshed if"
                + " it is more than half a day old, the first time a market tool is called for it, so its"
                + " data runs to the last trading day. Call get_prices or get_quote before saying a ticker"
                + " is missing; run_python can read a ticker's file only after that. " + PERIODS;
    }

    /**
     * Named periods are worked out in Java from today's date: the model got "this year" wrong when
     * left to compute it (it used its training year).
     */
    private static final String PERIODS = "For a period like these, pass period to get_prices and"
            + " get_risk_stats instead of working out the dates yourself: \"this year\" or \"year to date\""
            + " is ytd; \"last month\" is 1m; \"the past year\" or \"the last 12 months\" is 1y; \"the past"
            + " 5 years\" is 5y; \"in 2022\" is 2022.";

    /** Offline: the stored data, with its dates. */
    private String storedData() {
        return market.dataCoverage()
                .map(c -> "The market data covers " + c.first() + " to " + c.last() + " (last fetched "
                        + c.fetchedAt().withOffsetSameInstant(ZoneOffset.UTC).toLocalDate()
                        + "). Only the tickers in it can be answered. " + PERIODS)
                .orElse("No market data has been imported yet: the market tools will find nothing.");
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

    /** An idempotency key sent again with a different request: it can't mean both. A 422. */
    static class KeyReusedException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        KeyReusedException(String key) {
            super("Idempotency key '" + key + "' was already used for a different question");
        }
    }

    /** The run has already finished, so it can't be changed (cancelled, for one). A 409. */
    static class FinishedException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        FinishedException(StoredRun run) {
            super("Run " + run.id() + " has already finished: it is "
                    + run.status().value());
        }
    }

    /** The run is still going (queued, running or waiting for a person): it can't be hidden. A 409. */
    static class NotFinishedException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        NotFinishedException(StoredRun run) {
            super("Run " + run.id() + " is still " + run.status().value() + ": cancel it first");
        }
    }

    /** A decision was sent for a run that isn't waiting for one. A 409. */
    static class NotAwaitingApprovalException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        NotAwaitingApprovalException(StoredRun run) {
            super("Run " + run.id() + " is " + run.status().value() + ", not waiting for an approval");
        }
    }
}
