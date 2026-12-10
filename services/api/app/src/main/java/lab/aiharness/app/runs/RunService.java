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
import lab.aiharness.app.marketdata.MarketQueries;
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

/**
 * Runs the research agent on one question, start to finish, in the calling thread (a virtual
 * thread per request, so waiting on the model is cheap). The run is saved after every piece of
 * work (one model call or one tool call), with its events, so it can be read while it runs and
 * resumed if the service stops (block 4.1).
 */
@Service
public class RunService {

    private static final Logger log = LoggerFactory.getLogger(RunService.class);

    private final AgentLoop loop;
    private final SystemPrompt prompt;
    private final Toolbox tools;
    private final MarketQueries market;
    private final RunStore store;
    private final InstantSource clock;

    RunService(
            AgentLoop loop,
            SystemPrompt prompt,
            Toolbox tools,
            MarketQueries market,
            RunStore store,
            InstantSource clock) {
        this.loop = loop;
        this.prompt = prompt;
        this.tools = tools;
        this.market = market;
        this.store = store;
        this.clock = clock;
    }

    public StoredRun ask(String question) {
        SystemPrompt filled = prompt();
        RunRequest request = new RunRequest(filled, question, tools, null, ModelOptions.DEFAULTS);
        RunState state = loop.start(request);
        StoredRun run = store.create(
                UUID.randomUUID(),
                question,
                filled.id(),
                RunStatus.RUNNING,
                state,
                clock.instant(),
                List.of(RunEvents.created(filled.id(), tools.specs().size())));
        // The question is user text: logged by length only, like every prompt (no content in logs).
        log.info(
                "Run {} started: prompt {}, {} tools, question of {} characters",
                run.id(),
                filled.id(),
                tools.specs().size(),
                question.length());
        while (!run.state().finished()) {
            run = advance(request, run);
        }
        log.info(
                "Run {} {} after {} model calls, {} tokens",
                run.id(),
                run.status().value(),
                run.state().steps().size(),
                run.state().usage().totalTokens());
        return run;
    }

    /** The run as saved, if there is one with this id. */
    public Optional<StoredRun> find(UUID id) {
        return store.find(id);
    }

    public List<RunStore.RunEvent> events(UUID id) {
        return store.events(id);
    }

    /** One piece of work, saved with its events. A bug marks the run failed, then propagates. */
    private StoredRun advance(RunRequest request, StoredRun run) {
        Instant started = clock.instant();
        RunState next;
        try {
            next = loop.advance(request, run.state());
        } catch (RuntimeException e) {
            log.error("Run {} failed", run.id(), e);
            store.save(run, RunStatus.FAILED, run.state(), clock.instant(), List.of(RunEvents.failed(e)));
            throw e;
        }
        Instant now = clock.instant();
        return store.save(
                run,
                RunEvents.status(next),
                next,
                now,
                RunEvents.between(run.state(), next, Duration.between(started, now)));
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
}
