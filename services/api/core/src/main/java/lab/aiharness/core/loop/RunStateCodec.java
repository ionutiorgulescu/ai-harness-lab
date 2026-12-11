package lab.aiharness.core.loop;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.IntStream;
import lab.aiharness.core.conversation.AssistantMessage;
import lab.aiharness.core.conversation.Message;
import lab.aiharness.core.conversation.SystemMessage;
import lab.aiharness.core.conversation.ToolCall;
import lab.aiharness.core.conversation.ToolMessage;
import lab.aiharness.core.conversation.UserMessage;
import lab.aiharness.core.gateway.InvalidToolCall;
import lab.aiharness.core.gateway.ModelReply;
import lab.aiharness.core.gateway.ModelReply.FinishReason;
import lab.aiharness.core.gateway.ModelReply.Usage;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonArray;
import lab.aiharness.core.json.JsonNull;
import lab.aiharness.core.json.JsonNumber;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.json.JsonString;
import lab.aiharness.core.loop.RunResult.Answered;
import lab.aiharness.core.loop.RunResult.Outcome;
import lab.aiharness.core.loop.RunResult.Stopped;
import org.jspecify.annotations.Nullable;

/**
 * {@link RunState} to JSON and back, so a run can be saved between pieces (a {@code jsonb}
 * column) and loaded by another process. Like {@code JSON.stringify} and {@code JSON.parse}
 * with a schema: decoding checks every field and says which one is wrong.
 *
 * <p>The JSON carries a {@code format} number. A change to the shape is a new number, and
 * decoding refuses one it doesn't know, rather than misreading a saved run.
 */
public final class RunStateCodec {

    /** The shape written by {@link #encode}. */
    public static final int FORMAT = 1;

    private RunStateCodec() {}

    public static JsonObject encode(RunState state) {
        Map<String, Json> counts = new LinkedHashMap<>();
        state.callCounts().forEach((call, count) -> counts.put(call, JsonNumber.of(count)));
        return JsonObject.builder()
                .put("format", FORMAT)
                .put("messages", array(state.messages(), RunStateCodec::message))
                .put("steps", array(state.steps(), RunStateCodec::step))
                .put("current", state.current() == null ? JsonNull.INSTANCE : step(state.current()))
                .put("callCounts", new JsonObject(counts))
                .put("usage", usage(state.usage()))
                .put("activeTime", state.activeTime().toString())
                .put("outcome", state.outcome() == null ? JsonNull.INSTANCE : outcome(state.outcome()))
                .put("approval", state.approval() == null ? JsonNull.INSTANCE : approval(state.approval()))
                .build();
    }

    /**
     * Reads a saved run state back.
     *
     * @throws IllegalArgumentException if the JSON is not a saved run state of a known format
     */
    public static RunState decode(JsonObject json) {
        Reader in = new Reader(json, "");
        int format = in.integer("format");
        if (format != FORMAT) {
            throw new IllegalArgumentException("Saved run state has format " + format + "; this code reads " + FORMAT);
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        Reader countsIn = in.object("callCounts");
        countsIn.json.members().keySet().forEach(call -> counts.put(call, countsIn.integer(call)));
        return new RunState(
                in.list("messages", RunStateCodec::readMessage),
                in.list("steps", RunStateCodec::readStep),
                in.nullable("current", RunStateCodec::readStep),
                counts,
                readUsage(in.object("usage")),
                in.duration("activeTime"),
                in.nullable("outcome", RunStateCodec::readOutcome),
                in.optional("approval", RunStateCodec::readApproval)); // added after format 1 was first saved
    }

    // --- Writing -----------------------------------------------------------------------------

    private static Json message(Message message) {
        return switch (message) {
            case SystemMessage m ->
                JsonObject.builder()
                        .put("role", "system")
                        .put("content", m.content())
                        .build();
            case UserMessage m ->
                JsonObject.builder()
                        .put("role", "user")
                        .put("content", m.content())
                        .build();
            case AssistantMessage m ->
                JsonObject.builder()
                        .put("role", "assistant")
                        .put("content", m.content())
                        .put("toolCalls", array(m.toolCalls(), RunStateCodec::toolCall))
                        .build();
            case ToolMessage m ->
                JsonObject.builder()
                        .put("role", "tool")
                        .put("toolCallId", m.toolCallId())
                        .put("content", m.content())
                        .build();
        };
    }

    private static Json toolCall(ToolCall call) {
        return JsonObject.builder()
                .put("id", call.id())
                .put("name", call.name())
                .put("arguments", call.arguments())
                .build();
    }

    private static Json step(Step step) {
        return JsonObject.builder()
                .put("number", step.number())
                .put("reply", reply(step.reply()))
                .put("toolExecutions", array(step.toolExecutions(), RunStateCodec::execution))
                .build();
    }

    private static Json reply(ModelReply reply) {
        return JsonObject.builder()
                .put("model", reply.model())
                .put("content", reply.content())
                .put("thinking", text(reply.thinking()))
                .put("toolCalls", array(reply.toolCalls(), RunStateCodec::toolCall))
                .put("invalidToolCalls", array(reply.invalidToolCalls(), RunStateCodec::invalidCall))
                .put("finishReason", reply.finishReason().name())
                .put("usage", usage(reply.usage()))
                .build();
    }

    private static Json invalidCall(InvalidToolCall call) {
        return JsonObject.builder()
                .put("id", call.id())
                .put("name", call.name())
                .put("rawArguments", call.rawArguments())
                .put(
                        "errors",
                        array(
                                call.errors(),
                                issue -> JsonObject.builder()
                                        .put("path", issue.path())
                                        .put("message", issue.message())
                                        .build()))
                .build();
    }

    private static Json execution(ToolExecution execution) {
        return JsonObject.builder()
                .put("callId", execution.callId())
                .put("toolName", execution.toolName())
                .put("status", execution.status().name())
                .put("observation", execution.observation())
                .put("elapsed", execution.elapsed().toString())
                .put("crash", text(execution.crash()))
                .put("rule", text(execution.rule()))
                .build();
    }

    private static Json approval(PendingApproval approval) {
        return JsonObject.builder()
                .put("callId", approval.callId())
                .put("tool", approval.tool())
                .put("arguments", approval.arguments())
                .put("rule", approval.rule())
                .put("reason", approval.reason())
                .put("requestedAt", approval.requestedAt().toString())
                .put(
                        "verdict",
                        approval.verdict() == null
                                ? JsonNull.INSTANCE
                                : new JsonString(approval.verdict().name()))
                .put("note", text(approval.note()))
                .build();
    }

    private static Json usage(Usage usage) {
        return JsonObject.builder()
                .put("promptTokens", usage.promptTokens())
                .put("completionTokens", usage.completionTokens())
                .build();
    }

    private static Json outcome(Outcome outcome) {
        return switch (outcome) {
            case Answered a ->
                JsonObject.builder()
                        .put("type", "answered")
                        .put("answer", a.answer())
                        .build();
            case Stopped s ->
                JsonObject.builder()
                        .put("type", "stopped")
                        .put("reason", s.reason().name())
                        .put("detail", s.detail())
                        .build();
        };
    }

    private static <T> JsonArray array(List<T> items, Function<T, Json> write) {
        return new JsonArray(items.stream().map(write).toList());
    }

    private static Json text(@Nullable String value) {
        return value == null ? JsonNull.INSTANCE : new JsonString(value);
    }

    // --- Reading -----------------------------------------------------------------------------

    private static Message readMessage(Reader in) {
        String role = in.string("role");
        return switch (role) {
            case "system" -> new SystemMessage(in.string("content"));
            case "user" -> new UserMessage(in.string("content"));
            case "assistant" ->
                new AssistantMessage(in.string("content"), in.list("toolCalls", RunStateCodec::readToolCall));
            case "tool" -> new ToolMessage(in.string("toolCallId"), in.string("content"));
            default -> throw in.problem("role", "an unknown role: '" + role + "'");
        };
    }

    private static ToolCall readToolCall(Reader in) {
        return new ToolCall(in.string("id"), in.string("name"), in.object("arguments").json);
    }

    private static Step readStep(Reader in) {
        return new Step(
                in.integer("number"),
                readReply(in.object("reply")),
                in.list("toolExecutions", RunStateCodec::readExecution));
    }

    private static ModelReply readReply(Reader in) {
        return new ModelReply(
                in.string("model"),
                in.string("content"),
                in.nullableString("thinking"),
                in.list("toolCalls", RunStateCodec::readToolCall),
                in.list("invalidToolCalls", RunStateCodec::readInvalidCall),
                in.constant("finishReason", FinishReason.class),
                readUsage(in.object("usage")));
    }

    private static InvalidToolCall readInvalidCall(Reader in) {
        return new InvalidToolCall(
                in.string("id"),
                in.string("name"),
                in.value("rawArguments"),
                in.list("errors", issue -> new InvalidToolCall.Issue(issue.string("path"), issue.string("message"))));
    }

    private static ToolExecution readExecution(Reader in) {
        return new ToolExecution(
                in.string("callId"),
                in.string("toolName"),
                in.constant("status", ToolExecution.Status.class),
                in.string("observation"),
                in.duration("elapsed"),
                in.nullableString("crash"),
                in.optionalString("rule")); // added after format 1 was first saved
    }

    private static PendingApproval readApproval(Reader in) {
        return new PendingApproval(
                in.string("callId"),
                in.string("tool"),
                in.object("arguments").json,
                in.string("rule"),
                in.string("reason"),
                in.instant("requestedAt"),
                in.value("verdict") instanceof JsonNull ? null : in.constant("verdict", PendingApproval.Verdict.class),
                in.nullableString("note"));
    }

    private static Usage readUsage(Reader in) {
        return new Usage(in.integer("promptTokens"), in.integer("completionTokens"));
    }

    private static Outcome readOutcome(Reader in) {
        String type = in.string("type");
        return switch (type) {
            case "answered" -> new Answered(in.string("answer"));
            case "stopped" -> new Stopped(in.constant("reason", StopReason.class), in.string("detail"));
            default -> throw in.problem("type", "an unknown outcome: '" + type + "'");
        };
    }

    /** Reads the fields of one JSON object, naming the path of any problem. */
    private static final class Reader {
        final JsonObject json;
        private final String path;

        Reader(JsonObject json, String path) {
            this.json = json;
            this.path = path;
        }

        Json value(String name) {
            return json.get(name).orElseThrow(() -> problem(name, "missing"));
        }

        String string(String name) {
            if (value(name) instanceof JsonString text) {
                return text.value();
            }
            throw problem(name, "not a string");
        }

        @Nullable String nullableString(String name) {
            return value(name) instanceof JsonNull ? null : string(name);
        }

        /** Like {@link #nullableString}, for a field states saved earlier don't have. */
        @Nullable String optionalString(String name) {
            return json.get(name).isEmpty() ? null : nullableString(name);
        }

        int integer(String name) {
            if (value(name) instanceof JsonNumber number) {
                try {
                    return number.value().intValueExact();
                } catch (ArithmeticException e) {
                    throw problem(name, "not a whole number");
                }
            }
            throw problem(name, "not a number");
        }

        Instant instant(String name) {
            String text = string(name);
            try {
                return Instant.parse(text);
            } catch (DateTimeParseException e) {
                throw problem(name, "not an instant: '" + text + "'");
            }
        }

        Duration duration(String name) {
            String text = string(name);
            try {
                return Duration.parse(text);
            } catch (DateTimeParseException e) {
                throw problem(name, "not a duration: '" + text + "'");
            }
        }

        <E extends Enum<E>> E constant(String name, Class<E> type) {
            String text = string(name);
            try {
                return Enum.valueOf(type, text);
            } catch (IllegalArgumentException e) {
                throw problem(name, "an unknown value: '" + text + "'");
            }
        }

        Reader object(String name) {
            if (value(name) instanceof JsonObject object) {
                return new Reader(object, path + "/" + name);
            }
            throw problem(name, "not an object");
        }

        <T> @Nullable T nullable(String name, Function<Reader, T> read) {
            return value(name) instanceof JsonNull ? null : read.apply(object(name));
        }

        /** Like {@link #nullable}, for a field states saved earlier don't have. */
        <T> @Nullable T optional(String name, Function<Reader, T> read) {
            return json.get(name).isEmpty() ? null : nullable(name, read);
        }

        <T> List<T> list(String name, Function<Reader, T> read) {
            if (!(value(name) instanceof JsonArray array)) {
                throw problem(name, "not an array");
            }
            return IntStream.range(0, array.elements().size())
                    .mapToObj(i -> {
                        if (array.elements().get(i) instanceof JsonObject element) {
                            return read.apply(new Reader(element, path + "/" + name + "/" + i));
                        }
                        throw problem(name + "/" + i, "not an object");
                    })
                    .toList();
        }

        IllegalArgumentException problem(String name, String what) {
            return new IllegalArgumentException("Saved run state: " + path + "/" + name + " is " + what);
        }
    }
}
