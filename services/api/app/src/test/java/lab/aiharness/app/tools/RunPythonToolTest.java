package lab.aiharness.app.tools;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import lab.aiharness.app.config.SandboxProperties;
import lab.aiharness.app.sandbox.Execution;
import lab.aiharness.app.sandbox.PythonSandbox;
import lab.aiharness.app.sandbox.SandboxException;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.tool.ToolResult;
import org.junit.jupiter.api.Test;

/** How each way the code can end reaches the model, with a fake sandbox. */
class RunPythonToolTest {

    private static final SandboxProperties LIMITS =
            new SandboxProperties(null, "sandbox:test", Duration.ofSeconds(30), 512, 1.0, 64, 64, 10_240);

    private static RunPythonTool tool(PythonSandbox sandbox) {
        return new RunPythonTool(sandbox, LIMITS);
    }

    private static ToolResult run(PythonSandbox sandbox, String code) {
        return tool(sandbox).execute(JsonObject.builder().put("code", code).build());
    }

    private static Execution ran(int exit, String stdout, String stderr) {
        return new Execution(exit, stdout, stderr, false, false, false, Duration.ofMillis(800));
    }

    @Test
    void the_model_is_told_the_data_and_the_limits() {
        var spec = tool(code -> ran(0, "", "")).spec();

        assertThat(spec.name()).isEqualTo("run_python");
        assertThat(spec.description())
                .contains("pandas", "/data/README.md", "print()", "30 seconds", "512 MB", "10 KB", "get_risk_stats");
        assertThat(spec.parameters().write()).contains("\"required\":[\"code\"]");
    }

    @Test
    void what_the_code_printed_comes_back() {
        ToolResult result = run(code -> ran(0, "max drawdown: -14.93%\n", ""), "print('...')");

        assertThat(result.observation()).isEqualTo("{\"stdout\":\"max drawdown: -14.93%\\n\"}");
    }

    @Test
    void warnings_come_back_with_the_output() {
        ToolResult result = run(code -> ran(0, "1\n", "FutureWarning: ...\n"), "print(1)");

        assertThat(result).isInstanceOf(ToolResult.Success.class);
        assertThat(result.observation()).contains("\"stderr\":\"FutureWarning: ...\\n\"");
    }

    @Test
    void cut_output_says_so() {
        var cut = new Execution(0, "x".repeat(100), "", false, false, true, Duration.ZERO);

        ToolResult result = run(code -> cut, "print('x' * 10**6)");

        assertThat(result.observation()).contains("\"truncated\":true", "print summaries");
    }

    @Test
    void code_that_prints_nothing_is_told_to_print() {
        ToolResult result = run(code -> ran(0, "", ""), "x = 1");

        assertThat(result).isInstanceOf(ToolResult.Failure.class);
        assertThat(result.observation()).contains("printed nothing");
    }

    @Test
    void a_python_error_comes_back_as_its_traceback() {
        ToolResult result = run(
                code -> ran(1, "loaded\n", "Traceback (most recent call last):\nKeyError: 'Close'\n"),
                "prices['Close']");

        assertThat(result).isInstanceOf(ToolResult.Failure.class);
        assertThat(result.observation())
                .contains("failed with exit code 1", "KeyError: 'Close'", "It printed before stopping:\\nloaded");
    }

    @Test
    void a_long_traceback_is_cut_to_its_end() {
        String traceback =
                "Traceback (most recent call last):\n" + "  pandas internals\n".repeat(40) + "KeyError: 'Date'\n";

        ToolResult result = run(code -> ran(1, "", traceback), "prices['Date']");

        assertThat(result.observation()).contains("...", "KeyError: 'Date'").doesNotContain("Traceback");
        assertThat(RunPythonTool.lastLines(traceback).lines()).hasSize(RunPythonTool.TRACEBACK_LINES + 1);
    }

    @Test
    void the_limits_it_hits_are_named() {
        var slow = new Execution(137, "", "", true, false, false, Duration.ofSeconds(30));
        var big = new Execution(137, "", "", false, true, false, Duration.ofSeconds(2));

        assertThat(run(code -> slow, "while True: pass").observation()).contains("longer than 30 seconds");
        assertThat(run(code -> big, "x = ' ' * 10**10").observation()).contains("more than 512 MB");
    }

    @Test
    void code_the_sandbox_refuses_is_a_failure_with_the_reason() {
        ToolResult result = run(
                code -> {
                    throw new IllegalArgumentException("The code contains a NUL character");
                },
                "print(1)\0");

        assertThat(result.observation()).isEqualTo("{\"error\":\"The code contains a NUL character.\"}");
    }

    @Test
    void a_sandbox_that_is_down_is_reported_without_its_details() {
        ToolResult result = run(
                code -> {
                    throw new SandboxException("Docker is not reachable at unix:///var/run/docker.sock");
                },
                "print(1)");

        assertThat(result).isInstanceOf(ToolResult.Failure.class);
        assertThat(result.observation())
                .contains("not available", "other tools")
                .doesNotContain("docker.sock");
    }

    @Test
    void a_missing_code_argument_is_a_failure() {
        ToolResult result =
                tool(code -> ran(0, "", "")).execute(JsonObject.builder().build());

        assertThat(result.observation()).contains("'code' is required");
    }
}
