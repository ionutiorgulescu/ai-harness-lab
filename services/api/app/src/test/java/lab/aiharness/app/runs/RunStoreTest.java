package lab.aiharness.app.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lab.aiharness.app.TestDatabase;
import lab.aiharness.app.runs.RunStore.NewEvent;
import lab.aiharness.app.runs.RunStore.StoredRun;
import lab.aiharness.core.conversation.AssistantMessage;
import lab.aiharness.core.conversation.SystemMessage;
import lab.aiharness.core.conversation.ToolCall;
import lab.aiharness.core.conversation.ToolMessage;
import lab.aiharness.core.conversation.UserMessage;
import lab.aiharness.core.gateway.InvalidToolCall;
import lab.aiharness.core.gateway.ModelReply;
import lab.aiharness.core.gateway.ModelReply.FinishReason;
import lab.aiharness.core.gateway.ModelReply.Usage;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonNumber;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.loop.RunResult.Answered;
import lab.aiharness.core.loop.RunState;
import lab.aiharness.core.loop.Step;
import lab.aiharness.core.loop.ToolExecution;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Runs and their events in a real Postgres: what goes in comes back, and nothing is lost. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class RunStoreTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
    }

    private static final Instant NOW = Instant.parse("2026-12-10T09:00:00.123456Z");

    @Autowired
    RunStore store;

    @Autowired
    JdbcClient jdbc;

    private static final ToolCall CALL = new ToolCall(
            "call_1",
            "get_quote",
            JsonObject.builder()
                    .put("symbol", "KO")
                    .put("price", new JsonNumber(new BigDecimal("61.20")))
                    .build());

    /** A state with every kind of thing in it: a step in progress, an invalid call, a crash. */
    private static RunState midway() {
        ModelReply reply = new ModelReply(
                "qwen3:8b",
                "",
                "Let me look \"KO\" up\n\t— ünïcödé",
                List.of(
                        CALL,
                        new ToolCall(
                                "call_3",
                                "get_quote",
                                JsonObject.builder().put("symbol", "PEP").build())),
                List.of(new InvalidToolCall(
                        "call_2",
                        "get_prices",
                        Json.of("{\"symbol\": KO"),
                        List.of(new InvalidToolCall.Issue("", "not valid JSON")))),
                FinishReason.TOOL_CALLS,
                new Usage(500, 30));
        Step current = new Step(
                1,
                reply,
                List.of(
                        new ToolExecution(
                                "call_2",
                                "get_prices",
                                ToolExecution.Status.INVALID_ARGUMENTS,
                                "{}",
                                Duration.ZERO,
                                null),
                        new ToolExecution(
                                "call_1",
                                "get_quote",
                                ToolExecution.Status.CRASHED,
                                "{\"error\":\"x\"}",
                                Duration.ofMillis(1234),
                                "java.lang.IllegalStateException: boom")));
        return new RunState(
                List.of(
                        new SystemMessage("You are a research agent."),
                        new UserMessage("What is KO at?"),
                        new AssistantMessage("", List.of(CALL)),
                        new ToolMessage("call_1", "{\"error\":\"x\"}")),
                List.of(),
                current,
                Map.of("get_quote{\"symbol\":\"KO\"}", 1),
                new Usage(500, 30),
                Duration.ofMillis(4321),
                null);
    }

    private StoredRun created(RunState state) {
        return store.create(
                UUID.randomUUID(),
                "What is KO at?",
                "research-agent@v3",
                RunStatus.RUNNING,
                state,
                NOW,
                List.of(new NewEvent(
                        "run.created", JsonObject.builder().put("tools", 9).build())),
                null);
    }

    @Test
    void a_saved_state_comes_back_exactly_as_it_was() {
        RunState state = midway();
        StoredRun run = created(state);

        StoredRun loaded = store.find(run.id()).orElseThrow();

        assertThat(loaded).isEqualTo(run);
        assertThat(loaded.state()).isEqualTo(state); // 61.20 stays 61.20, not 61.2
        assertThat(loaded.createdAt()).isEqualTo(NOW); // to the microsecond
    }

    @Test
    void each_save_adds_one_to_the_version_and_appends_events_in_order() {
        StoredRun run = created(midway());
        RunState done = new RunState(
                List.of(), List.of(), null, Map.of(), Usage.NONE, Duration.ZERO, new Answered("KO is at $61.20."));

        StoredRun saved = store.save(
                run,
                RunStatus.ANSWERED,
                done,
                NOW.plusSeconds(5),
                List.of(
                        new NewEvent("model.replied", JsonObject.builder().build()),
                        new NewEvent("run.finished", JsonObject.builder().build())));

        assertThat(saved.version()).isEqualTo(1);
        assertThat(store.find(run.id()).orElseThrow()).isEqualTo(saved);
        assertThat(saved.finishedAt()).isEqualTo(NOW.plusSeconds(5));
        assertThat(store.events(run.id()))
                .extracting(e -> e.seq() + " " + e.type())
                .containsExactly("1 run.created", "2 model.replied", "3 run.finished");
    }

    @Test
    void a_save_from_an_old_version_is_refused_and_changes_nothing() {
        StoredRun loaded = created(midway());
        StoredRun first = store.save(loaded, RunStatus.RUNNING, midway(), NOW, List.of());

        assertThatThrownBy(() -> store.save(
                        loaded,
                        RunStatus.CANCELLED,
                        midway(),
                        NOW,
                        List.of(new NewEvent("x", JsonObject.builder().build()))))
                .isInstanceOf(RunStore.StaleException.class)
                .hasMessage("Run " + loaded.id() + " changed since version 0 was loaded");
        assertThat(store.find(loaded.id()).orElseThrow()).isEqualTo(first);
        assertThat(store.events(loaded.id())).hasSize(1); // the refused save's event was rolled back
    }

    @Test
    void a_finished_run_cannot_change_status() {
        StoredRun run = created(midway());
        StoredRun cancelled = store.save(run, RunStatus.CANCELLED, midway(), NOW, List.of());

        assertThatThrownBy(() -> store.save(cancelled, RunStatus.RUNNING, midway(), NOW, List.of()))
                .hasMessage("Run " + run.id() + " can't go from cancelled to running");
    }

    @Test
    void events_cannot_be_changed_or_deleted_even_with_plain_sql() {
        StoredRun run = created(midway());

        assertThatThrownBy(() -> jdbc.sql("update run_events set type = 'edited' where run_id = :id")
                        .param("id", run.id())
                        .update())
                .hasMessageContaining("run_events is append-only: UPDATE is not allowed");
        assertThatThrownBy(() -> jdbc.sql("delete from run_events where run_id = :id")
                        .param("id", run.id())
                        .update())
                .hasMessageContaining("run_events is append-only: DELETE is not allowed");
        assertThat(store.events(run.id())).extracting(RunStore.RunEvent::type).containsExactly("run.created");
    }

    @Test
    void a_nul_character_from_a_tool_does_not_stop_the_run_being_saved() {
        // Postgres jsonb refuses \u0000; a tool printing one must not break the save.
        RunState state = new RunState(
                List.of(new UserMessage("a\u0000b")), List.of(), null, Map.of(), Usage.NONE, Duration.ZERO, null);

        StoredRun run = created(state);

        assertThat(store.find(run.id()).orElseThrow().state().messages()).containsExactly(new UserMessage("a�b"));
    }

    @Test
    void an_unknown_run_is_empty() {
        assertThat(store.find(UUID.randomUUID())).isEmpty();
    }

    @Test
    void the_runs_list_pages_newest_first_without_repeating_or_skipping_runs_created_together() {
        // Long ago, so they don't top other tests' lists; the cursor below shows only these runs.
        Instant together = Instant.parse("2000-01-01T00:00:00.000001Z");
        Instant before = together.minusSeconds(1);
        List<StoredRun> runs = List.of(at(together), at(together), at(together), at(before), at(before));
        List<UUID> newestFirst = runs.stream()
                .sorted(Comparator.comparing(StoredRun::createdAt)
                        // Postgres orders uuids byte by byte, like their text; Java's compareTo doesn't.
                        .thenComparing(run -> run.id().toString())
                        .reversed())
                .map(StoredRun::id)
                .toList();

        // Pages of two: the first page boundary falls between runs created at the same instant.
        List<UUID> seen = new ArrayList<>();
        RunCursor cursor = new RunCursor(together.plusSeconds(1), UUID.randomUUID());
        for (int page = 0; page < 3; page++) {
            List<StoredRun> found = store.page(2, cursor);
            found.forEach(run -> seen.add(run.id()));
            cursor = new RunCursor(found.getLast().createdAt(), found.getLast().id());
        }

        assertThat(seen.subList(0, 5)).containsExactlyElementsOf(newestFirst);
        assertThat(seen).doesNotHaveDuplicates();
    }

    @Test
    void a_cursor_survives_its_text_form_and_refuses_text_it_did_not_make() {
        RunCursor cursor = new RunCursor(NOW, UUID.randomUUID());

        assertThat(RunCursor.decode(cursor.encoded())).isEqualTo(cursor);
        assertThatThrownBy(() -> RunCursor.decode("not a cursor")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RunCursor.decode("bm9wZQ")).isInstanceOf(IllegalArgumentException.class); // "nope"
    }

    private StoredRun at(Instant createdAt) {
        return store.create(
                UUID.randomUUID(),
                "Which tickers are there?",
                "research-agent@v3",
                RunStatus.QUEUED,
                midway(),
                createdAt,
                List.of(),
                null);
    }

    @Test
    void a_state_saved_before_denials_existed_still_reads() {
        StoredRun run = created(midway());
        // States saved before block 4.2 have no "rule" on their tool calls.
        jdbc.sql("""
                        update runs set state = jsonb_set(state, '{current,toolExecutions}',
                            (select jsonb_agg(e - 'rule') from jsonb_array_elements(state->'current'->'toolExecutions') e))
                        where id = :id
                        """).param("id", run.id()).update();

        assertThat(store.find(run.id()).orElseThrow().state()).isEqualTo(run.state());
    }
}
