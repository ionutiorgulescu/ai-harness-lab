package lab.aiharness.app.tools;

import java.util.LinkedHashMap;
import java.util.Map;
import lab.aiharness.app.marketdata.LiveMarketData;
import lab.aiharness.app.marketdata.MarketQueries;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.json.JsonString;
import lab.aiharness.core.tool.SideEffect;
import lab.aiharness.core.tool.Tool;
import lab.aiharness.core.tool.ToolContext;
import lab.aiharness.core.tool.ToolResult;
import lab.aiharness.core.tool.ToolSpec;
import org.jspecify.annotations.Nullable;

/**
 * What every market tool shares: the spec, reading the arguments, checking the ticker (fetching
 * it first if it is missing or stale, ADR 0020), and turning a {@link ToolProblem} into a failure
 * the model reads. A result about one ticker says how recent its data is. A real bug still
 * throws, and the agent loop reports it as a crash.
 */
abstract class MarketTool implements Tool {

    protected final MarketQueries queries;
    private final LiveMarketData live;
    private final ToolSpec spec;

    MarketTool(MarketQueries queries, LiveMarketData live, String name, String description, String parameters) {
        this(queries, live, name, description, parameters, false);
    }

    /** {@code untrustedOutput}: the result holds third-party text (see {@code ToolSpec}). */
    MarketTool(
            MarketQueries queries,
            LiveMarketData live,
            String name,
            String description,
            String parameters,
            boolean untrustedOutput) {
        this.queries = queries;
        this.live = live;
        this.spec = new ToolSpec(name, description, ToolJson.object(parameters), SideEffect.NONE, untrustedOutput);
    }

    @Override
    public final ToolSpec spec() {
        return spec;
    }

    /** Outside a run: no run to count new tickers against. */
    @Override
    public final ToolResult execute(JsonObject arguments) {
        return execute(new Arguments(arguments, null));
    }

    @Override
    public final ToolResult execute(JsonObject arguments, ToolContext context) {
        return execute(new Arguments(arguments, context.runId().orElse(null)));
    }

    private ToolResult execute(Arguments arguments) {
        try {
            return ToolResult.success(dated(run(arguments), arguments.checked()));
        } catch (ToolProblem problem) {
            return ToolResult.failure(problem.answer());
        }
    }

    abstract Json run(Arguments arguments);

    /** The call's ticker, fetched first if the data doesn't have it or it is stale. */
    final String knownSymbol(Arguments arguments) {
        try {
            LiveMarketData.Checked checked = live.check(arguments.symbol(), arguments.runId());
            arguments.checked(checked);
            return checked.symbol();
        } catch (LiveMarketData.UnavailableException e) {
            throw new ToolProblem(e.answer());
        }
    }

    /** The result, with how recent the ticker's data is, and why it is older than it should be. */
    private static Json dated(Json result, LiveMarketData.@Nullable Checked checked) {
        if (checked == null || !(result instanceof JsonObject object)) {
            return result;
        }
        Map<String, Json> members = new LinkedHashMap<>(object.members());
        if (checked.dataAsOf() != null) {
            members.put("dataAsOf", new JsonString(checked.dataAsOf().toString()));
        }
        if (checked.warning() != null) {
            members.put("dataWarning", new JsonString(checked.warning()));
        }
        return new JsonObject(members);
    }

    static final String SYMBOL_ONLY = """
            {"type": "object",
             "properties": {"symbol": {"type": "string", "description": "Ticker, e.g. AAPL"}},
             "required": ["symbol"],
             "additionalProperties": false}
            """;
}
