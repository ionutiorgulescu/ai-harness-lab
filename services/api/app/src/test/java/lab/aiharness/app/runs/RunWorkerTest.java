package lab.aiharness.app.runs;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lab.aiharness.app.TestDatabase;
import lab.aiharness.app.runs.RunStore.StoredRun;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The real background workers, several runs at once. Closed afterwards, so its workers stop. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"harness.worker.enabled=true", "harness.worker.concurrency=2", "harness.worker.poll-interval=10ms"
        })
@DirtiesContext
@Import(ToolThenAnswer.class)
class RunWorkerTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
    }

    @Autowired
    RunService runs;

    @Autowired
    ToolThenAnswer model;

    @Autowired
    JdbcClient jdbc;

    @Test
    void two_workers_finish_ten_runs_and_do_every_piece_exactly_once() throws Exception {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            ids.add(runs.submit("Which tickers are there? (" + i + ")").id());
        }

        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (ids.stream().anyMatch(id -> !runs.find(id).orElseThrow().status().isFinal())) {
            assertThat(System.nanoTime()).as("all runs finished in time").isLessThan(deadline);
            Thread.sleep(20);
        }

        for (UUID id : ids) {
            StoredRun run = runs.find(id).orElseThrow();
            assertThat(run.status()).isEqualTo(RunStatus.ANSWERED);
            assertThat(run.state().steps()).hasSize(2);
            assertThat(run.state().steps().getFirst().toolExecutions()).hasSize(1);
            // Three pieces, each announced then saved: six saves, none refused, none twice.
            assertThat(run.version()).isEqualTo(6);
        }
        assertThat(model.calls).hasValue(20); // two model calls per run, none repeated
        assertThat(jdbc.sql("select count(*) from run_jobs")
                        .query(Integer.class)
                        .single())
                .isZero();
    }
}
