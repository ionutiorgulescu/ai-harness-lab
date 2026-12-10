package lab.aiharness.core.gateway;

import static java.util.Objects.requireNonNull;

import java.util.List;
import lab.aiharness.core.conversation.AssistantMessage;
import lab.aiharness.core.conversation.ToolCall;
import org.jspecify.annotations.Nullable;

/**
 * The model's reply.
 *
 * @param model the model that answered
 * @param content the reply text; empty when the model only called tools
 * @param thinking the model's reasoning, when thinking was asked for
 * @param toolCalls valid tool calls, ready for the policy to decide on
 * @param invalidToolCalls calls whose arguments the gateway could not make valid; never run
 * @param finishReason why the model stopped
 * @param usage the tokens the call used
 */
public record ModelReply(
        String model,
        String content,
        @Nullable String thinking,
        List<ToolCall> toolCalls,
        List<InvalidToolCall> invalidToolCalls,
        FinishReason finishReason,
        Usage usage) {

    public ModelReply {
        requireNonNull(model, "model");
        requireNonNull(content, "content");
        toolCalls = List.copyOf(toolCalls);
        invalidToolCalls = List.copyOf(invalidToolCalls);
        requireNonNull(finishReason, "finishReason");
        requireNonNull(usage, "usage");
    }

    /** The reply as a history entry for the next call. */
    public AssistantMessage asMessage() {
        return new AssistantMessage(content, toolCalls);
    }

    public enum FinishReason {
        /** The model finished its answer. */
        STOP,
        /** The model called tools (valid or invalid) and waits for their results. */
        TOOL_CALLS,
        /** The token limit cut the reply off. */
        LENGTH
    }

    public record Usage(int promptTokens, int completionTokens) {
        public Usage {
            if (promptTokens < 0 || completionTokens < 0) {
                throw new IllegalArgumentException("Token counts can't be negative");
            }
        }

        public static final Usage NONE = new Usage(0, 0);

        public int totalTokens() {
            return promptTokens + completionTokens;
        }

        public Usage plus(Usage other) {
            return new Usage(promptTokens + other.promptTokens, completionTokens + other.completionTokens);
        }
    }
}
