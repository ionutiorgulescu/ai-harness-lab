package lab.aiharness.app.tools;

import lab.aiharness.app.marketdata.MarketQueries;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.tool.SideEffect;
import lab.aiharness.core.tool.Tool;
import lab.aiharness.core.tool.ToolResult;
import lab.aiharness.core.tool.ToolSpec;

/**
 * What every market tool shares: the spec, reading the arguments, checking the ticker, and
 * turning a {@link ToolProblem} into a failure the model reads. A real bug still throws, and the
 * agent loop reports it as a crash.
 */
abstract class MarketTool implements Tool {

    protected final MarketQueries queries;
    private final ToolSpec spec;

    MarketTool(MarketQueries queries, String name, String description, String parameters) {
        this(queries, name, description, parameters, false);
    }

    /** {@code untrustedOutput}: the result holds third-party text (see {@code ToolSpec}). */
    MarketTool(MarketQueries queries, String name, String description, String parameters, boolean untrustedOutput) {
        this.queries = queries;
        this.spec = new ToolSpec(name, description, ToolJson.object(parameters), SideEffect.NONE, untrustedOutput);
    }

    @Override
    public final ToolSpec spec() {
        return spec;
    }

    @Override
    public final ToolResult execute(JsonObject arguments) {
        try {
            return ToolResult.success(run(new Arguments(arguments)));
        } catch (ToolProblem problem) {
            return ToolResult.failure(problem.answer());
        }
    }

    abstract Json run(Arguments arguments);

    /** The call's ticker, if the data has it. */
    final String knownSymbol(Arguments arguments) {
        String symbol = arguments.symbol();
        if (!queries.exists(symbol)) {
            throw new ToolProblem("Unknown ticker '" + symbol + "'. Call list_tickers for the symbols available.");
        }
        return symbol;
    }

    static final String SYMBOL_ONLY = """
            {"type": "object",
             "properties": {"symbol": {"type": "string", "description": "Ticker, e.g. AAPL"}},
             "required": ["symbol"],
             "additionalProperties": false}
            """;
}
