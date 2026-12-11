package lab.aiharness.app.tools;

import lab.aiharness.app.paper.OrderRefusedException;
import lab.aiharness.app.paper.PaperAccount;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.tool.SideEffect;
import lab.aiharness.core.tool.Tool;
import lab.aiharness.core.tool.ToolContext;
import lab.aiharness.core.tool.ToolResult;
import lab.aiharness.core.tool.ToolSpec;

/**
 * What the paper tools that change the account share: they need the call's idempotency key, and
 * a refusal from the account (not enough cash, unknown ticker) goes back to the model as a
 * failure it can read.
 */
abstract class PaperTool implements Tool {

    protected final PaperAccount account;
    private final ToolSpec spec;

    PaperTool(PaperAccount account, String name, String description, String parameters, SideEffect effect) {
        this.account = account;
        this.spec = new ToolSpec(name, description, ToolJson.object(parameters), effect);
    }

    @Override
    public final ToolSpec spec() {
        return spec;
    }

    @Override
    public final ToolResult execute(JsonObject arguments) {
        throw new UnsupportedOperationException(spec.name() + " needs its call's idempotency key");
    }

    @Override
    public final ToolResult execute(JsonObject arguments, ToolContext context) {
        try {
            return ToolResult.success(run(new Arguments(arguments), context.idempotencyKey()));
        } catch (ToolProblem problem) {
            return ToolResult.failure(problem.answer());
        } catch (OrderRefusedException refused) {
            return ToolResult.failure(String.valueOf(refused.getMessage()));
        }
    }

    abstract Json run(Arguments arguments, String idempotencyKey);
}
