package lab.aiharness.app.gateway;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import lab.aiharness.app.json.JsonValues;
import lab.aiharness.core.conversation.AssistantMessage;
import lab.aiharness.core.conversation.Message;
import lab.aiharness.core.conversation.SystemMessage;
import lab.aiharness.core.conversation.ToolCall;
import lab.aiharness.core.conversation.ToolMessage;
import lab.aiharness.core.conversation.UserMessage;
import lab.aiharness.core.gateway.InvalidToolCall;
import lab.aiharness.core.gateway.ModelOptions;
import lab.aiharness.core.gateway.ModelReply;
import lab.aiharness.core.gateway.ModelReply.FinishReason;
import lab.aiharness.core.gateway.ModelReply.Usage;
import lab.aiharness.core.gateway.ModelRequest;
import lab.aiharness.core.tool.ToolSpec;
import lab.aiharness.gateway.client.model.ChatOptions;
import lab.aiharness.gateway.client.model.ChatRequest;
import lab.aiharness.gateway.client.model.ChatResponse;
import lab.aiharness.gateway.client.model.ToolDefinition;
import lab.aiharness.gateway.client.model.ToolDefinitionParameters;
import lab.aiharness.gateway.client.model.ValidationIssue;
import org.jspecify.annotations.Nullable;

/**
 * Maps core's types to the generated wire types and back, like DTO mappers in a NestJS service.
 * Each direction is one function, so a contract change shows up here as a compile error.
 *
 * <p>The generated message and tool-call classes share names with core's, so they are written
 * with their package.
 */
final class WireMapping {

    private WireMapping() {}

    static ChatRequest toWire(ModelRequest request) {
        ChatRequest wire = new ChatRequest()
                .model(request.model())
                .messages(request.messages().stream().map(WireMapping::toWire).toList());
        if (!request.tools().isEmpty()) {
            wire.tools(request.tools().stream().map(WireMapping::toWire).toList());
        }
        ChatOptions options = toWire(request.options());
        if (options != null) {
            wire.options(options);
        }
        return wire;
    }

    private static lab.aiharness.gateway.client.model.Message toWire(Message message) {
        // The role is written by Jackson from the class (the contract's discriminator).
        return switch (message) {
            case SystemMessage system ->
                new lab.aiharness.gateway.client.model.SystemMessage().content(system.content());
            case UserMessage user -> new lab.aiharness.gateway.client.model.UserMessage().content(user.content());
            case AssistantMessage assistant -> {
                var wire = new lab.aiharness.gateway.client.model.AssistantMessage().content(assistant.content());
                if (!assistant.toolCalls().isEmpty()) {
                    wire.toolCalls(assistant.toolCalls().stream()
                            .map(WireMapping::toWire)
                            .toList());
                }
                yield wire;
            }
            case ToolMessage tool ->
                new lab.aiharness.gateway.client.model.ToolMessage()
                        .toolCallId(tool.toolCallId())
                        .content(tool.content());
        };
    }

    private static lab.aiharness.gateway.client.model.ToolCall toWire(ToolCall call) {
        return new lab.aiharness.gateway.client.model.ToolCall()
                .id(call.id())
                .name(call.name())
                .arguments(JsonValues.toWireObject(call.arguments()))
                .repairs(null); // our own history: nothing to report
    }

    private static ToolDefinition toWire(ToolSpec spec) {
        ToolDefinitionParameters parameters = new ToolDefinitionParameters();
        JsonValues.toWireObject(spec.parameters()).forEach((keyword, value) -> {
            if (keyword.equals("type")) {
                parameters.type(value);
            } else {
                parameters.putAdditionalProperty(keyword, value);
            }
        });
        return new ToolDefinition()
                .name(spec.name())
                .description(spec.description())
                .parameters(parameters);
    }

    /** Only the options that are set, or nothing: the gateway's defaults apply to the rest. */
    private static @Nullable ChatOptions toWire(ModelOptions options) {
        if (options.equals(ModelOptions.DEFAULTS)) {
            return null;
        }
        return new ChatOptions()
                .temperature(options.temperature() == null ? null : BigDecimal.valueOf(options.temperature()))
                .maxTokens(options.maxTokens())
                .seed(options.seed())
                .think(options.think() ? true : null);
    }

    static ModelReply fromWire(ChatResponse response) {
        var message = required(response.getMessage(), "message");
        var usage = required(response.getUsage(), "usage");
        return new ModelReply(
                required(response.getModel(), "model"),
                required(message.getContent(), "message.content"),
                message.getThinking(),
                message.getToolCalls().stream().map(WireMapping::fromWire).toList(),
                response.getInvalidToolCalls().stream()
                        .map(WireMapping::fromWire)
                        .toList(),
                switch (required(response.getFinishReason(), "finish_reason")) {
                    case STOP -> FinishReason.STOP;
                    case TOOL_CALLS -> FinishReason.TOOL_CALLS;
                    case LENGTH -> FinishReason.LENGTH;
                },
                new Usage(
                        required(usage.getPromptTokens(), "usage.prompt_tokens"),
                        required(usage.getCompletionTokens(), "usage.completion_tokens")));
    }

    private static ToolCall fromWire(lab.aiharness.gateway.client.model.ToolCall call) {
        return new ToolCall(
                required(call.getId(), "tool_calls.id"),
                required(call.getName(), "tool_calls.name"),
                JsonValues.toCoreObject(call.getArguments()));
    }

    private static InvalidToolCall fromWire(lab.aiharness.gateway.client.model.InvalidToolCall call) {
        List<InvalidToolCall.Issue> errors =
                call.getErrors().stream().map(WireMapping::fromWire).toList();
        return new InvalidToolCall(
                required(call.getId(), "invalid_tool_calls.id"),
                required(call.getName(), "invalid_tool_calls.name"),
                JsonValues.toCore(call.getRawArguments()),
                errors);
    }

    private static InvalidToolCall.Issue fromWire(ValidationIssue issue) {
        return new InvalidToolCall.Issue(required(issue.getPath(), "path"), required(issue.getMessage(), "message"));
    }

    /** The contract requires the field; a reply without it is the gateway breaking the contract. */
    private static <T> T required(@Nullable T value, String field) {
        return Objects.requireNonNull(value, () -> "The gateway's reply has no " + field);
    }
}
