package lab.aiharness.app.runs;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The run queue (ADR 0013): one row per run with work left, in Postgres. Plain SQL (ADR 0009).
 * The writes that go with a state change ({@link #enqueue}, {@link #next}, {@link #remove}) join
 * the caller's transaction; {@link #claim} and {@link #extend} commit on their own, so no
 * transaction stays open while a worker waits on the model. Like BullMQ's worker and its job
 * lock, with Postgres in place of Redis.
 */
@Repository
public class RunQueue {

    /** A claimed job: the run, and which try of its next piece this is (1 for the first). */
    public record Job(UUID runId, int attempt) {}

    private final JdbcClient jdbc;

    RunQueue(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Queues a new run's first piece, due now. */
    void enqueue(UUID runId) {
        jdbc.sql("insert into run_jobs (run_id, run_at) values (:id, clock_timestamp())")
                .param("id", runId)
                .update();
    }

    /**
     * Takes the oldest due job that nobody holds, and leases it to {@code worker}. Skips rows other
     * workers are claiming at the same moment ({@code skip locked}) instead of waiting for them.
     */
    public Optional<Job> claim(String worker, Duration lease) {
        return jdbc.sql("""
                        update run_jobs
                        set locked_by = :worker,
                            locked_until = clock_timestamp() + make_interval(secs => :lease),
                            attempts = attempts + 1
                        where run_id = (
                            select run_id from run_jobs
                            where run_at <= clock_timestamp()
                              and (locked_until is null or locked_until < clock_timestamp())
                            order by run_at
                            limit 1
                            for update skip locked)
                        returning run_id, attempts
                        """)
                .param("worker", worker)
                .param("lease", seconds(lease))
                .query((rs, row) -> new Job(rs.getObject("run_id", UUID.class), rs.getInt("attempts")))
                .optional();
    }

    /** The heartbeat: extends the lease. False if the worker no longer holds it. */
    public boolean extend(UUID runId, String worker, Duration lease) {
        return jdbc.sql("""
                        update run_jobs set locked_until = clock_timestamp() + make_interval(secs => :lease)
                        where run_id = :id and locked_by = :worker
                        """)
                        .param("lease", seconds(lease))
                        .param("id", runId)
                        .param("worker", worker)
                        .update()
                == 1;
    }

    /** A piece is saved and the run has more to do: its next piece is due now, a fresh job. */
    void next(UUID runId) {
        jdbc.sql("""
                        update run_jobs
                        set run_at = clock_timestamp(), attempts = 0, locked_by = null, locked_until = null
                        where run_id = :id
                        """).param("id", runId).update();
    }

    /** A try failed: hand the job back, due again after {@code backoff}. Attempts are kept. */
    public void retryLater(UUID runId, String worker, Duration backoff) {
        jdbc.sql("""
                        update run_jobs
                        set run_at = clock_timestamp() + make_interval(secs => :backoff),
                            locked_by = null, locked_until = null
                        where run_id = :id and locked_by = :worker
                        """)
                .param("backoff", seconds(backoff))
                .param("id", runId)
                .param("worker", worker)
                .update();
    }

    /** The run has no more work: finished, cancelled or failed. */
    void remove(UUID runId) {
        jdbc.sql("delete from run_jobs where run_id = :id").param("id", runId).update();
    }

    private static double seconds(Duration duration) {
        return duration.toMillis() / 1000.0;
    }
}
