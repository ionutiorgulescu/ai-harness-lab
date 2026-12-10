package lab.aiharness.app.runs;

import java.time.InstantSource;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import lab.aiharness.app.marketdata.MarketQueries;
import lab.aiharness.core.gateway.ModelOptions;
import lab.aiharness.core.loop.AgentLoop;
import lab.aiharness.core.loop.RunRequest;
import lab.aiharness.core.loop.RunResult;
import lab.aiharness.core.prompt.SystemPrompt;
import lab.aiharness.core.tool.Toolbox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Runs the research agent on one question, start to finish, in the calling thread (a virtual
 * thread per request, so waiting on the model is cheap). Durable runs come in block 4.1.
 */
@Service
public class RunService {

    private static final Logger log = LoggerFactory.getLogger(RunService.class);

    private final AgentLoop loop;
    private final SystemPrompt prompt;
    private final Toolbox tools;
    private final MarketQueries market;
    private final InstantSource clock;

    RunService(AgentLoop loop, SystemPrompt prompt, Toolbox tools, MarketQueries market, InstantSource clock) {
        this.loop = loop;
        this.prompt = prompt;
        this.tools = tools;
        this.market = market;
        this.clock = clock;
    }

    /** A finished run and its id. */
    public record CompletedRun(String id, RunResult result) {}

    public CompletedRun ask(String question) {
        String id = UUID.randomUUID().toString();
        // The question is user text: logged by length only, like every prompt (no content in logs).
        log.info(
                "Run {} started: prompt {}, {} tools, question of {} characters",
                id,
                prompt.id(),
                tools.specs().size(),
                question.length());
        RunResult result = loop.run(new RunRequest(prompt(), question, tools, null, ModelOptions.DEFAULTS));
        String outcome = switch (result.outcome()) {
            case RunResult.Answered ignored -> "answered";
            case RunResult.Stopped stopped -> "stopped (" + stopped.reason() + ")";
        };
        log.info(
                "Run {} {} after {} model calls, {} tokens",
                id,
                outcome,
                result.steps().size(),
                result.usage().totalTokens());
        return new CompletedRun(id, result);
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
