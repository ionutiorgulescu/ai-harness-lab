package lab.aiharness.app.tools;

import java.util.List;
import lab.aiharness.app.config.SandboxProperties;
import lab.aiharness.app.sandbox.Execution;
import lab.aiharness.app.sandbox.PythonSandbox;
import lab.aiharness.app.sandbox.SandboxException;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.tool.Tool;
import lab.aiharness.core.tool.ToolResult;
import lab.aiharness.core.tool.ToolSpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs Python the model wrote, in the sandbox (ADR 0014), for the calculations the market tools
 * don't give: drawdowns, volatility, correlations, comparisons.
 *
 * <p>Every way the code can end becomes something the model can act on: what it printed, or a
 * failure that says what to change (a traceback, a limit it hit). Only printed output comes back,
 * so code that prints nothing is a failure too: the model learns to print its results.
 */
final class RunPythonTool implements Tool {

    private static final Logger log = LoggerFactory.getLogger(RunPythonTool.class);

    /** How much of a traceback the model gets back: the end, where the error is. */
    static final int TRACEBACK_LINES = 12;

    private final PythonSandbox sandbox;
    private final SandboxProperties limits;
    private final ToolSpec spec;

    RunPythonTool(PythonSandbox sandbox, SandboxProperties limits) {
        this.sandbox = sandbox;
        this.limits = limits;
        this.spec = new ToolSpec(
                "run_python",
                "Runs Python 3.14 with pandas, numpy and matplotlib in an isolated sandbox and returns"
                        + " what it printed. For returns use get_prices, and for drawdown, volatility"
                        + " or the best and worst day use get_risk_stats: they are already computed."
                        + " The market data is in /data as CSV files: /data/README.md"
                        + " describes them (prices/<SYMBOL>.csv has date, open, high, low, close,"
                        + " adj_close, volume). There is no network. Only printed output comes back, so"
                        + " print() every result you need. Limits: "
                        + limits.timeout().toSeconds()
                        + " seconds, "
                        + limits.memoryMb()
                        + " MB of memory, "
                        + limits.outputLimitBytes() / 1024
                        + " KB of output.",
                ToolJson.object("""
                        {"type": "object",
                         "properties": {"code": {"type": "string",
                           "description": "A complete Python program that prints its results"}},
                         "required": ["code"],
                         "additionalProperties": false}
                        """));
    }

    @Override
    public ToolSpec spec() {
        return spec;
    }

    @Override
    public ToolResult execute(JsonObject arguments) {
        String code;
        try {
            code = new Arguments(arguments).string("code");
        } catch (ToolProblem problem) {
            return ToolResult.failure(problem.answer());
        }
        Execution run;
        try {
            run = sandbox.run(code);
        } catch (IllegalArgumentException e) {
            return ToolResult.failure(e.getMessage() + ".");
        } catch (SandboxException e) {
            // The details are for the operator; the model only needs to know to go on without it.
            log.warn("run_python could not run: {}", e.getMessage());
            return ToolResult.failure("The sandbox is not available right now. Answer with the other tools,"
                    + " and say that a calculation could not be run.");
        }
        return result(run);
    }

    private ToolResult result(Execution run) {
        if (run.timedOut()) {
            return ToolResult.failure(withOutput(
                    "The code ran longer than " + limits.timeout().toSeconds()
                            + " seconds and was stopped. Work on less data, or avoid loops over rows.",
                    run));
        }
        if (run.outOfMemory()) {
            return ToolResult.failure(withOutput(
                    "The code used more than " + limits.memoryMb()
                            + " MB of memory and was stopped. Load only the columns and files you need.",
                    run));
        }
        if (run.exitCode() != 0) {
            String error = run.stderr().isBlank() ? "(no error message)" : lastLines(run.stderr());
            return ToolResult.failure(
                    withOutput("The code failed with exit code " + run.exitCode() + ":\n" + error, run));
        }
        if (run.stdout().isBlank()) {
            return ToolResult.failure("The code ran but printed nothing. print() the results you need.");
        }
        var out = JsonObject.builder().put("stdout", run.stdout());
        if (!run.stderr().isBlank()) {
            out.put("stderr", run.stderr()); // warnings, e.g. a pandas FutureWarning
        }
        if (run.truncated()) {
            out.put("truncated", true)
                    .put(
                            "note",
                            "The output was cut at " + limits.outputLimitBytes() / 1024
                                    + " KB: print summaries, not whole tables.");
        }
        return ToolResult.success(out.build());
    }

    /**
     * The end of a traceback: the error and the lines that led to it. The start is mostly
     * pandas' own internals, which cost tokens and don't help the model fix its code.
     */
    static String lastLines(String stderr) {
        List<String> lines = stderr.strip().lines().toList();
        if (lines.size() <= TRACEBACK_LINES) {
            return String.join("\n", lines);
        }
        return "...\n" + String.join("\n", lines.subList(lines.size() - TRACEBACK_LINES, lines.size()));
    }

    /** What the code printed before it failed often says how far it got. */
    private static String withOutput(String message, Execution run) {
        return run.stdout().isBlank()
                ? message
                : message + "\nIt printed before stopping:\n" + run.stdout().strip();
    }
}
