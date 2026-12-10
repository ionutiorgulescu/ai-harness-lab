package lab.aiharness.core.loop;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Supplier;
import lab.aiharness.core.conversation.ToolCall;
import lab.aiharness.core.gateway.InvalidToolCall;
import lab.aiharness.core.gateway.ModelGateway;
import lab.aiharness.core.gateway.ModelReply;
import lab.aiharness.core.gateway.ModelReply.FinishReason;
import lab.aiharness.core.gateway.ModelReply.Usage;
import lab.aiharness.core.gateway.ModelRequest;
import lab.aiharness.core.json.JsonObject;

/** A model gateway that answers from a script and records every request, like a jest.fn(). */
final class ScriptedGateway implements ModelGateway {

    static final Usage USAGE = new Usage(100, 20);

    private final Deque<Supplier<ModelReply>> script = new ArrayDeque<>();
    final List<ModelRequest> requests = new ArrayList<>();

    ScriptedGateway then(ModelReply reply) {
        script.add(() -> reply);
        return this;
    }

    ScriptedGateway thenThrow(RuntimeException error) {
        script.add(() -> {
            throw error;
        });
        return this;
    }

    /** Replies with the same tool call forever: a model going in circles. */
    ScriptedGateway alwaysCalling(ToolCall call) {
        for (int i = 0; i < 50; i++) {
            then(calls(call));
        }
        return this;
    }

    @Override
    public ModelReply chat(ModelRequest request) {
        requests.add(request);
        Supplier<ModelReply> next = script.poll();
        if (next == null) {
            throw new AssertionError("The script has no reply left for call " + requests.size());
        }
        return next.get();
    }

    static ModelReply answer(String content) {
        return new ModelReply("qwen3:8b", content, null, List.of(), List.of(), FinishReason.STOP, USAGE);
    }

    static ModelReply calls(ToolCall... calls) {
        return new ModelReply("qwen3:8b", "", null, List.of(calls), List.of(), FinishReason.TOOL_CALLS, USAGE);
    }

    static ModelReply invalidCall(InvalidToolCall call) {
        return new ModelReply("qwen3:8b", "", null, List.of(), List.of(call), FinishReason.TOOL_CALLS, USAGE);
    }

    static ToolCall call(String id, String tool, JsonObject arguments) {
        return new ToolCall(id, tool, arguments);
    }
}
