package lab.aiharness.app.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import lab.aiharness.app.TestDatabase;
import lab.aiharness.app.runs.RunQueue.Job;
import lab.aiharness.app.runs.RunStore.RunEvent;
import lab.aiharness.app.runs.RunStore.StoredRun;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.loop.ToolExecution;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * What happens to a run when things go wrong: a worker dies, a piece keeps failing, someone
 * cancels mid-piece. The background workers are off; the test plays the workers, claiming jobs
 * and calling {@link RunService#work} itself, so every step is under its control.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"harness.worker.retry-backoff=0s", "harness.worker.max-attempts=3"})
@Import(ToolThenAnswer.class)
class RunServiceTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
    }

    private static final Duration LEASE = Duration.ofMinutes(1);

    @Autowired
    RunService runs;

    @Autowired
    RunQueue queue;

    @Autowired
    ToolThenAnswer model;

    @Autowired
    JdbcClient jdbc;

    @AfterEach
    void leave_no_jobs() {
        jdbc.sql("delete from run_jobs").update(); // or another class's workers would take them
    }

    @BeforeEach
    void reset() {
        jdbc.sql("delete from run_jobs").update(); // jobs left by other test classes
        model.reset();
    }

    /** Plays one worker: claims the next due job and does its piece. */
    private Job claimAndWork(String worker) {
        Job job = queue.claim(worker, LEASE).orElseThrow();
        runs.work(job, worker);
        return job;
    }

    /** The worker holding the job died: its lease runs out without a heartbeat. */
    private void leaseRunsOut() {
        jdbc.sql("update run_jobs set locked_until = clock_timestamp() - interval '1 second'")
                .update();
    }

    private StoredRun stored(UUID id) {
        return runs.find(id).orElseThrow();
    }

    private List<String> eventTypes(UUID id) {
        return runs.events(id).stream().map(RunEvent::type).toList();
    }

    private boolean hasJob(UUID id) {
        return jdbc.sql("select count(*) from run_jobs where run_id = :id")
                        .param("id", id)
                        .query(Integer.class)
                        .single()
                > 0;
    }

    @Test
    void a_run_is_queued_then_worked_piece_by_piece_to_its_answer() {
        StoredRun run = runs.submit("Which tickers are there?");
        assertThat(run.status()).isEqualTo(RunStatus.QUEUED);

        claimAndWork("a"); // the model asks for a tool
        assertThat(stored(run.id()).status()).isEqualTo(RunStatus.RUNNING);
        claimAndWork("a"); // the tool
        claimAndWork("a"); // the model answers

        assertThat(stored(run.id()).status()).isEqualTo(RunStatus.ANSWERED);
        assertThat(queue.claim("a", LEASE)).isEmpty(); // nothing left to do
        assertThat(eventTypes(run.id()))
                .containsExactly(
                        "run.created",
                        "model.started",
                        "model.replied",
                        "tool.started",
                        "tool.finished",
                        "model.started",
                        "model.replied",
                        "run.finished");
        // Each piece is announced before it runs: which piece, by which worker, on which try.
        RunEvent toolStarted = runs.events(run.id()).get(3);
        assertThat(toolStarted.data().get("tool")).contains(Json.of("list_tickers"));
        assertThat(toolStarted.data().get("callId")).contains(Json.of("call_1"));
        assertThat(toolStarted.data().get("worker")).contains(Json.of("a"));
        assertThat(toolStarted.data().get("attempt")).contains(Json.of(1));
    }

    @Test
    void when_a_worker_dies_another_picks_the_run_up_without_redoing_what_was_saved() {
        UUID id = runs.submit("Which tickers are there?").id();
        claimAndWork("a"); // a saves the model's reply...
        assertThat(queue.claim("a", LEASE)).isPresent(); // ...takes the tool call, and dies before doing it

        assertThat(queue.claim("b", LEASE)).isEmpty(); // a's lease still holds
        leaseRunsOut();
        Job retried = claimAndWork("b");
        claimAndWork("b");

        assertThat(retried.attempt()).isEqualTo(2);
        // a died before announcing the tool call; b announced it, on the second try.
        List<RunEvent> toolStarted = runs.events(id).stream()
                .filter(event -> event.type().equals("tool.started"))
                .toList();
        assertThat(toolStarted).hasSize(1);
        assertThat(toolStarted.getFirst().data().get("worker")).contains(Json.of("b"));
        assertThat(toolStarted.getFirst().data().get("attempt")).contains(Json.of(2));
        StoredRun run = stored(id);
        assertThat(run.status()).isEqualTo(RunStatus.ANSWERED);
        assertThat(model.calls).hasValue(2); // the first reply was not asked for again
        assertThat(run.state().steps().getFirst().toolExecutions())
                .extracting(ToolExecution::callId)
                .containsExactly("call_1"); // the tool ran once
    }

    @Test
    void a_piece_that_keeps_failing_fails_the_run_after_the_last_try() {
        UUID id = runs.submit("Which tickers are there?").id();
        model.before = request -> {
            throw new IllegalStateException("a bug");
        };

        for (int attempt = 1; attempt <= 3; attempt++) {
            assertThat(claimAndWork("a").attempt()).isEqualTo(attempt);
        }

        assertThat(stored(id).status()).isEqualTo(RunStatus.FAILED);
        assertThat(stored(id).finishedAt()).isNotNull();
        assertThat(hasJob(id)).isFalse();
        RunEvent failed = runs.events(id).getLast();
        assertThat(failed.type()).isEqualTo("run.failed");
        assertThat(failed.data().get("attempts")).contains(Json.of(3));
    }

    @Test
    void a_piece_whose_workers_keep_dying_fails_the_run_too() {
        UUID id = runs.submit("Which tickers are there?").id();
        for (int i = 0; i < 3; i++) {
            assertThat(queue.claim("doomed", LEASE)).isPresent(); // claimed, then the process dies
            leaseRunsOut();
        }

        claimAndWork("survivor"); // the 4th claim

        assertThat(stored(id).status()).isEqualTo(RunStatus.FAILED);
        assertThat(model.calls).hasValue(0);
        assertThat(hasJob(id)).isFalse();
    }

    @Test
    void cancelling_during_a_piece_drops_that_piece_and_ends_the_run() throws Exception {
        UUID id = runs.submit("Which tickers are there?").id();
        CountDownLatch inModelCall = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        model.before = request -> {
            inModelCall.countDown();
            await(release);
        };
        Thread worker = Thread.ofVirtual().start(() -> claimAndWork("a"));
        assertThat(inModelCall.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(stored(id).status()).isEqualTo(RunStatus.RUNNING); // announced before the call

        StoredRun cancelled = runs.cancel(id).orElseThrow();
        release.countDown(); // the model replies after all; the worker tries to save
        worker.join(Duration.ofSeconds(10));

        assertThat(cancelled.status()).isEqualTo(RunStatus.CANCELLED);
        assertThat(stored(id).status()).isEqualTo(RunStatus.CANCELLED);
        assertThat(stored(id).state().steps()).isEmpty(); // the late reply was not saved
        assertThat(stored(id).state().current()).isNull();
        assertThat(eventTypes(id)).containsExactly("run.created", "model.started", "run.cancelled");
        assertThat(hasJob(id)).isFalse();
    }

    @Test
    void a_finished_run_cannot_be_cancelled_and_an_unknown_one_is_not_found() {
        UUID id = runs.submit("Which tickers are there?").id();
        for (int i = 0; i < 3; i++) {
            claimAndWork("a");
        }

        assertThatThrownBy(() -> runs.cancel(id))
                .isInstanceOf(RunService.FinishedException.class)
                .hasMessage("Run " + id + " has already finished: it is answered");
        assertThat(runs.cancel(UUID.randomUUID())).isEmpty();
    }

    @Test
    void a_job_left_over_for_a_finished_run_is_cleared() {
        UUID id = runs.submit("Which tickers are there?").id();
        assertThat(runs.cancel(id)).isPresent();
        jdbc.sql("insert into run_jobs (run_id, run_at) values (:id, clock_timestamp())")
                .param("id", id)
                .update(); // say, from a bug or a manual insert

        claimAndWork("a");

        assertThat(hasJob(id)).isFalse();
        assertThat(model.calls).hasValue(0);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
