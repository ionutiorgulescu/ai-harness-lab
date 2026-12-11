package lab.aiharness.app.runs;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lab.aiharness.app.json.JsonValues;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonArray;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.json.JsonString;
import lab.aiharness.core.loop.RunResult;
import lab.aiharness.core.loop.RunState;
import lab.aiharness.core.loop.RunStateCodec;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Saves runs and their events. Plain SQL (ADR 0009). Every save checks the version it was loaded
 * at (optimistic locking, like TypeORM's {@code @VersionColumn}), and writes the run's new events
 * in the same transaction, so the history always matches the state.
 */
@Repository
public class RunStore {

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    /** Postgres refuses U+0000 in jsonb; a NUL a tool printed is saved as U+FFFD instead. */
    private static final String NUL = "\u0000";

    private static final String REPLACEMENT = "�";

    private final JdbcClient jdbc;

    RunStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** A run as saved, and the version to give back when saving it again. */
    public record StoredRun(
            UUID id,
            String question,
            String promptId,
            RunStatus status,
            RunState state,
            int version,
            Instant createdAt,
            Instant updatedAt,
            @Nullable Instant finishedAt,
            @Nullable Instant hiddenAt) {

        /** The run's result, once it has finished. */
        public RunResult result() {
            return state.result();
        }
    }

    /** A request's idempotency key and the hash of what was asked with it. */
    public record IdempotencyKey(String key, String requestHash) {}

    /** An event to append: its type and figures. The store numbers and times it. */
    public record NewEvent(String type, JsonObject data) {}

    /** An event as saved. */
    public record RunEvent(int seq, String type, JsonObject data, Instant createdAt) {}

    /**
     * Stores a new run.
     *
     * @param idempotency the request's key, if it had one
     * @throws org.springframework.dao.DuplicateKeyException if a run already has that key
     */
    @Transactional
    public StoredRun create(
            UUID id,
            String question,
            String promptId,
            RunStatus status,
            RunState state,
            Instant now,
            List<NewEvent> events,
            @Nullable IdempotencyKey idempotency) {
        if (status.isFinal()) {
            throw new IllegalArgumentException("A run starts queued or running, not " + status.value());
        }
        jdbc.sql("""
                        insert into runs (id, question, prompt_id, status, state, version, created_at, updated_at,
                            idempotency_key, request_hash)
                        values (:id, :question, :promptId, :status, cast(:state as jsonb), 0, :now, :now,
                            :key, :hash)
                        """)
                .param("key", idempotency == null ? null : idempotency.key())
                .param("hash", idempotency == null ? null : idempotency.requestHash())
                .param("id", id)
                .param("question", question)
                .param("promptId", promptId)
                .param("status", status.value())
                .param("state", text(RunStateCodec.encode(state)))
                .param("now", utc(now))
                .update();
        append(id, 0, now, events);
        return new StoredRun(id, question, promptId, status, state, 0, now, now, null, null);
    }

    /**
     * Saves the run's new status and state, if nobody saved it since {@code run} was loaded.
     *
     * @throws StaleException if someone did
     * @throws IllegalArgumentException if the run can't move from its status to {@code status}
     */
    @Transactional
    public StoredRun save(StoredRun run, RunStatus status, RunState state, Instant now, List<NewEvent> events) {
        if (!run.status().canBecome(status)) {
            throw new IllegalArgumentException(
                    "Run " + run.id() + " can't go from " + run.status().value() + " to " + status.value());
        }
        Instant finishedAt = status.isFinal() ? now : null;
        int updated = jdbc.sql("""
                        update runs
                        set status = :status, state = cast(:state as jsonb), version = version + 1,
                            updated_at = :now, finished_at = :finishedAt
                        where id = :id and version = :version
                        """)
                .param("status", status.value())
                .param("state", text(RunStateCodec.encode(state)))
                .param("now", utc(now))
                .param("finishedAt", finishedAt == null ? null : utc(finishedAt))
                .param("id", run.id())
                .param("version", run.version())
                .update();
        if (updated == 0) {
            throw new StaleException(run.id(), run.version());
        }
        // The update holds the run's row lock until commit, so no one else appends meanwhile.
        int lastSeq = jdbc.sql("select coalesce(max(seq), 0) from run_events where run_id = :id")
                .param("id", run.id())
                .query(Integer.class)
                .single();
        append(run.id(), lastSeq, now, events);
        return new StoredRun(
                run.id(),
                run.question(),
                run.promptId(),
                status,
                state,
                run.version() + 1,
                run.createdAt(),
                now,
                finishedAt,
                run.hiddenAt());
    }

    public Optional<StoredRun> find(UUID id) {
        return jdbc.sql("""
                        select id, question, prompt_id, status, state::text as state, version, created_at,
                            updated_at, finished_at, hidden_at
                        from runs where id = :id
                        """).param("id", id).query(RunStore::run).optional();
    }

    /**
     * Takes a finished run off the list. Only a finished run: the status check is in the same
     * statement, so a run can't be hidden while a worker moves it on. Hiding it again keeps the
     * first time.
     *
     * @return whether the run is now hidden (false: it isn't finished)
     */
    public boolean hide(UUID id, Instant now) {
        return jdbc.sql("""
                        update runs set hidden_at = coalesce(hidden_at, :now)
                        where id = :id and status not in ('queued', 'running', 'awaiting_approval')
                        """).param("id", id).param("now", utc(now)).update() == 1;
    }

    /**
     * Up to {@code limit} shown runs, newest first, starting just after {@code after} (or at the newest
     * run). Ordered by creation time, then id, so runs created at the same instant keep one order.
     */
    public List<StoredRun> page(int limit, @Nullable RunCursor after) {
        String where = after == null ? "" : "and (created_at, id) < (:at, :id)";
        var query = jdbc.sql("""
                        select id, question, prompt_id, status, state::text as state, version, created_at,
                            updated_at, finished_at, hidden_at
                        from runs where hidden_at is null %s
                        order by created_at desc, id desc
                        limit :limit
                        """.formatted(where)).param("limit", limit);
        if (after != null) {
            query = query.param("at", utc(after.createdAt())).param("id", after.id());
        }
        return query.query(RunStore::run).list();
    }

    /** The run created with this idempotency key, and the hash of the request that created it. */
    public Optional<Keyed> findByIdempotencyKey(String key) {
        return jdbc.sql("select id, request_hash from runs where idempotency_key = :key")
                .param("key", key)
                .query((rs, row) -> new Keyed(rs.getObject("id", UUID.class), rs.getString("request_hash")))
                .optional();
    }

    /** A run found by its idempotency key. */
    public record Keyed(UUID id, String requestHash) {}

    /** The run's events after {@code afterSeq}, in order. */
    public List<RunEvent> eventsAfter(UUID id, int afterSeq) {
        return jdbc.sql("""
                        select seq, type, data::text as data, created_at
                        from run_events where run_id = :id and seq > :after order by seq
                        """)
                .param("id", id)
                .param("after", afterSeq)
                .query((rs, row) -> new RunEvent(
                        rs.getInt("seq"),
                        rs.getString("type"),
                        object(rs.getString("data")),
                        instant(rs, "created_at")))
                .list();
    }

    public List<RunEvent> events(UUID id) {
        return eventsAfter(id, 0);
    }

    private void append(UUID id, int lastSeq, Instant now, List<NewEvent> events) {
        int seq = lastSeq;
        for (NewEvent event : events) {
            jdbc.sql("""
                            insert into run_events (run_id, seq, type, data, created_at)
                            values (:id, :seq, :type, cast(:data as jsonb), :now)
                            """)
                    .param("id", id)
                    .param("seq", ++seq)
                    .param("type", event.type())
                    .param("data", text(event.data()))
                    .param("now", utc(now))
                    .update();
        }
    }

    private static StoredRun run(ResultSet rs, int row) throws SQLException {
        String finished = rs.getString("finished_at");
        String hidden = rs.getString("hidden_at");
        return new StoredRun(
                rs.getObject("id", UUID.class),
                rs.getString("question"),
                rs.getString("prompt_id"),
                RunStatus.of(rs.getString("status")),
                RunStateCodec.decode(object(rs.getString("state"))),
                rs.getInt("version"),
                instant(rs, "created_at"),
                instant(rs, "updated_at"),
                finished == null ? null : instant(rs, "finished_at"),
                hidden == null ? null : instant(rs, "hidden_at"));
    }

    // --- JSON text: core values <-> what Postgres stores ---------------------------------

    static String text(JsonObject value) {
        return JSON.writeValueAsString(JsonValues.toWire(withoutNul((Json) value)));
    }

    static JsonObject object(String text) {
        return JsonValues.toCoreObject(JSON.readValue(text, Object.class));
    }

    private static Json withoutNul(Json value) {
        return switch (value) {
            case JsonString s
            when s.value().contains(NUL) -> new JsonString(s.value().replace(NUL, REPLACEMENT));
            case JsonObject o -> {
                var members = new LinkedHashMap<String, Json>();
                o.members().forEach((k, v) -> members.put(k.replace(NUL, REPLACEMENT), withoutNul(v)));
                yield new JsonObject(members);
            }
            case JsonArray a -> {
                List<Json> elements = new ArrayList<>();
                a.elements().forEach(e -> elements.add(withoutNul(e)));
                yield new JsonArray(elements);
            }
            default -> value;
        };
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }

    /**
     * Someone else saved the run after it was loaded: saving would overwrite their work. Load it
     * again and redo the piece, or leave the run to whoever has it.
     */
    static class StaleException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        StaleException(UUID id, int version) {
            super("Run " + id + " changed since version " + version + " was loaded");
        }
    }
}
