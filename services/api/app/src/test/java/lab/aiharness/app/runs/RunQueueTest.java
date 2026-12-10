package lab.aiharness.app.runs;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import lab.aiharness.app.TestDatabase;
import lab.aiharness.app.runs.RunQueue.Job;
import lab.aiharness.core.gateway.ModelReply.Usage;
import lab.aiharness.core.loop.RunState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The job table's SQL against a real Postgres: claims, leases, heartbeats and retries. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class RunQueueTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
    }

    private static final Duration LEASE = Duration.ofMinutes(1);

    @Autowired
    RunQueue queue;

    @Autowired
    RunStore store;

    @Autowired
    JdbcClient jdbc;

    @AfterEach
    void leave_no_jobs() {
        jdbc.sql("delete from run_jobs").update(); // or another class's workers would take them
    }

    @BeforeEach
    void empty_queue() {
        jdbc.sql("delete from run_jobs").update(); // jobs left by other test classes
    }

    private UUID queued() {
        UUID id = UUID.randomUUID();
        RunState state = new RunState(List.of(), List.of(), null, Map.of(), Usage.NONE, Duration.ZERO, null);
        store.create(id, "q", "test@v1", RunStatus.QUEUED, state, Instant.now(), List.of(), null);
        queue.enqueue(id);
        return id;
    }

    @Test
    void a_claimed_job_is_nobody_elses_until_its_lease_runs_out() {
        UUID id = queued();

        assertThat(queue.claim("a", LEASE)).contains(new Job(id, 1));
        assertThat(queue.claim("b", LEASE)).isEmpty();

        jdbc.sql("update run_jobs set locked_until = clock_timestamp() - interval '1 second'")
                .update(); // worker a died: no heartbeat
        assertThat(queue.claim("b", LEASE)).contains(new Job(id, 2)); // the second try
        assertThat(queue.extend(id, "a", LEASE)).isFalse(); // a's lease is gone
        assertThat(queue.extend(id, "b", LEASE)).isTrue();
    }

    @Test
    void many_workers_claiming_at_once_never_get_the_same_job() throws Exception {
        for (int i = 0; i < 20; i++) {
            queued();
        }
        Set<UUID> claimed = ConcurrentHashMap.newKeySet();
        List<Job> all = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> done = new ArrayList<>();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int w = 0; w < 8; w++) {
                String name = "worker-" + w;
                done.add(workers.submit(() -> {
                    go.await();
                    for (Optional<Job> job = queue.claim(name, LEASE);
                            job.isPresent();
                            job = queue.claim(name, LEASE)) {
                        all.add(job.get());
                        claimed.add(job.get().runId());
                    }
                    return null;
                }));
            }
            go.countDown();
        }
        for (Future<?> worker : done) {
            worker.get(); // rethrows anything a worker threw
        }

        assertThat(all).hasSize(20); // every job once...
        assertThat(claimed).hasSize(20); // ...and no job twice
    }

    @Test
    void a_failed_try_is_due_again_after_the_backoff_and_a_saved_piece_starts_fresh() {
        UUID id = queued();
        assertThat(queue.claim("a", LEASE)).isPresent();

        queue.retryLater(id, "a", Duration.ofHours(1));
        assertThat(queue.claim("b", LEASE)).isEmpty(); // not due yet

        jdbc.sql("update run_jobs set run_at = clock_timestamp()").update(); // an hour later
        assertThat(queue.claim("b", LEASE)).contains(new Job(id, 2));

        queue.next(id); // b saved the piece: the next one is a new job
        assertThat(queue.claim("c", LEASE)).contains(new Job(id, 1));
    }

    @Test
    void only_the_lease_holder_can_hand_a_job_back() {
        UUID id = queued();
        assertThat(queue.claim("a", LEASE)).isPresent();

        queue.retryLater(id, "intruder", Duration.ZERO);

        assertThat(queue.claim("b", LEASE)).isEmpty(); // still a's
    }

    @Test
    void the_oldest_due_job_goes_first() {
        UUID first = queued();
        UUID second = queued();

        assertThat(queue.claim("a", LEASE).orElseThrow().runId()).isEqualTo(first);
        assertThat(queue.claim("a", LEASE).orElseThrow().runId()).isEqualTo(second);
    }
}
