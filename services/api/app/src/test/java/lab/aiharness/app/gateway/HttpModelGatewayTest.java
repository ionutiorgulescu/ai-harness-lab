package lab.aiharness.app.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import lab.aiharness.app.config.GatewayProperties;
import lab.aiharness.core.conversation.AssistantMessage;
import lab.aiharness.core.conversation.SystemMessage;
import lab.aiharness.core.conversation.ToolCall;
import lab.aiharness.core.conversation.ToolMessage;
import lab.aiharness.core.conversation.UserMessage;
import lab.aiharness.core.gateway.InvalidToolCall;
import lab.aiharness.core.gateway.ModelGatewayException;
import lab.aiharness.core.gateway.ModelGatewayException.Kind;
import lab.aiharness.core.gateway.ModelOptions;
import lab.aiharness.core.gateway.ModelReply;
import lab.aiharness.core.gateway.ModelReply.FinishReason;
import lab.aiharness.core.gateway.ModelReply.Usage;
import lab.aiharness.core.gateway.ModelRequest;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonArray;
import lab.aiharness.core.json.JsonNumber;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.tool.ToolSpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The adapter against a fake gateway (WireMock) over real HTTP. */
class HttpModelGatewayTest {

    @RegisterExtension
    static final WireMockExtension gateway = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private static final ModelRequest QUESTION =
            new ModelRequest(null, List.of(new UserMessage("Price of KO?")), List.of(), ModelOptions.DEFAULTS);

    private static final String ANSWER = """
            {"model":"qwen3:8b","message":{"role":"assistant","content":"KO trades at 61.","tool_calls":[]},
             "invalid_tool_calls":[],"finish_reason":"stop","usage":{"prompt_tokens":120,"completion_tokens":9},
             "timings":{"total_ms":900.5,"load_ms":1.2,"prompt_ms":100.0,"generation_ms":799.3}}""";

    private final List<Duration> waits = new ArrayList<>();

    private HttpModelGateway client(String baseUrl, Duration timeout) {
        var properties = new GatewayProperties(baseUrl, timeout, 2, Duration.ofMillis(100));
        return new HttpModelGateway(GatewayConfiguration.chatApi(properties), 2, Duration.ofMillis(100), waits::add);
    }

    private HttpModelGateway client() {
        return client(gateway.baseUrl(), Duration.ofSeconds(5));
    }

    @Test
    void sends_the_conversation_in_the_contracts_shape() {
        gateway.stubFor(post("/v1/chat").willReturn(okJson(ANSWER)));
        ToolCall call = new ToolCall(
                "call_1", "get_quote", JsonObject.builder().put("symbol", "KO").build());
        ToolSpec quote = new ToolSpec(
                "get_quote",
                "Latest price of a stock.",
                JsonObject.builder()
                        .put("type", "object")
                        .put(
                                "properties",
                                JsonObject.builder()
                                        .put(
                                                "symbol",
                                                JsonObject.builder()
                                                        .put("type", "string")
                                                        .build())
                                        .build())
                        .put("required", JsonArray.of(Json.of("symbol")))
                        .build());

        client().chat(new ModelRequest(
                null,
                List.of(
                        new SystemMessage("Be brief."),
                        new UserMessage("Price of KO?"),
                        new AssistantMessage("", List.of(call)),
                        new ToolMessage("call_1", "{\"price\":61}")),
                List.of(quote),
                new ModelOptions(null, 256, null, false)));

        // Exact match: every field the contract expects, and nothing else (no nulls, no model).
        gateway.verify(postRequestedFor(urlEqualTo("/v1/chat")).withRequestBody(equalToJson("""
                {"messages":[
                   {"role":"system","content":"Be brief."},
                   {"role":"user","content":"Price of KO?"},
                   {"role":"assistant","content":"","tool_calls":[{"id":"call_1","name":"get_quote","arguments":{"symbol":"KO"}}]},
                   {"role":"tool","tool_call_id":"call_1","content":"{\\"price\\":61}"}],
                 "tools":[{"name":"get_quote","description":"Latest price of a stock.",
                   "parameters":{"type":"object","properties":{"symbol":{"type":"string"}},"required":["symbol"]}}],
                 "options":{"max_tokens":256}}""")));
        String body = gateway.getAllServeEvents().getFirst().getRequest().getBodyAsString();
        assertThat(body).doesNotContain("null").containsOnlyOnce("\"role\":\"user\"");
    }

    @Test
    void reads_the_reply_into_cores_types() {
        gateway.stubFor(post("/v1/chat").willReturn(okJson("""
                {"model":"qwen3:8b",
                 "message":{"role":"assistant","content":"","thinking":"Need the price.",
                   "tool_calls":[{"id":"call_1","name":"get_quote","arguments":{"symbol":"KO","limit":5,"ratio":0.1},"repairs":["/limit: \\"5\\" → 5"]}]},
                 "invalid_tool_calls":[{"id":"call_2","name":"get_quote","raw_arguments":"{oops",
                   "errors":[{"path":"","message":"not JSON"}]}],
                 "finish_reason":"tool_calls","usage":{"prompt_tokens":300,"completion_tokens":40},
                 "timings":{"total_ms":1,"load_ms":0,"prompt_ms":0,"generation_ms":1}}""")));

        ModelReply reply = client().chat(QUESTION);

        assertThat(reply.thinking()).isEqualTo("Need the price.");
        assertThat(reply.toolCalls())
                .containsExactly(new ToolCall(
                        "call_1",
                        "get_quote",
                        JsonObject.builder()
                                .put("symbol", "KO")
                                .put("limit", 5)
                                .put("ratio", JsonNumber.of(0.1))
                                .build()));
        assertThat(reply.invalidToolCalls())
                .containsExactly(new InvalidToolCall(
                        "call_2", "get_quote", Json.of("{oops"), List.of(new InvalidToolCall.Issue("", "not JSON"))));
        assertThat(reply.finishReason()).isEqualTo(FinishReason.TOOL_CALLS);
        assertThat(reply.usage()).isEqualTo(new Usage(300, 40));
    }

    @ParameterizedTest(name = "{0} {1} -> {2}")
    @CsvSource({
        "404, model-not-found,   MODEL_NOT_FOUND",
        "503, model-unavailable, MODEL_UNAVAILABLE",
        "504, model-timeout,     MODEL_TIMEOUT",
        "502, model-error,       MODEL_ERROR",
        "422, context-overflow,  CONTEXT_OVERFLOW",
        "422, invalid-request,   INVALID_REQUEST",
    })
    void problem_responses_become_failures_of_the_matching_kind(int status, String type, Kind kind) {
        gateway.stubFor(post("/v1/chat").willReturn(problem(status, type)));

        assertThatThrownBy(() -> client().chat(QUESTION)).isInstanceOfSatisfying(ModelGatewayException.class, e -> {
            assertThat(e.kind()).isEqualTo(kind);
            assertThat(e.getMessage()).isEqualTo("A title: some detail");
        });
    }

    @Test
    void an_error_page_that_is_not_a_problem_is_judged_by_its_status() {
        gateway.stubFor(post("/v1/chat").willReturn(aResponse().withStatus(400).withBody("<html>Bad</html>")));

        assertThatThrownBy(() -> client().chat(QUESTION)).isInstanceOfSatisfying(ModelGatewayException.class, e -> {
            assertThat(e.kind()).isEqualTo(Kind.INVALID_REQUEST);
            assertThat(e.getMessage()).isEqualTo("HTTP 400");
        });
    }

    @Test
    void a_failure_that_comes_back_quickly_is_retried_with_a_doubling_wait() {
        gateway.stubFor(post("/v1/chat")
                .inScenario("loading")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(problem(503, "model-unavailable"))
                .willSetStateTo("still loading"));
        gateway.stubFor(post("/v1/chat")
                .inScenario("loading")
                .whenScenarioStateIs("still loading")
                .willReturn(problem(503, "model-unavailable"))
                .willSetStateTo("ready"));
        gateway.stubFor(post("/v1/chat")
                .inScenario("loading")
                .whenScenarioStateIs("ready")
                .willReturn(okJson(ANSWER)));

        ModelReply reply = client().chat(QUESTION);

        assertThat(reply.content()).isEqualTo("KO trades at 61.");
        assertThat(waits).containsExactly(Duration.ofMillis(100), Duration.ofMillis(200));
    }

    @Test
    void retries_stop_after_the_configured_number() {
        gateway.stubFor(post("/v1/chat").willReturn(problem(503, "model-unavailable")));

        assertThatThrownBy(() -> client().chat(QUESTION)).isInstanceOf(ModelGatewayException.class);
        assertThat(gateway.getAllServeEvents()).hasSize(3); // the first try and two retries
    }

    @Test
    void a_failure_that_would_fail_again_is_not_retried() {
        gateway.stubFor(post("/v1/chat").willReturn(problem(422, "context-overflow")));

        assertThatThrownBy(() -> client().chat(QUESTION)).isInstanceOf(ModelGatewayException.class);
        assertThat(gateway.getAllServeEvents()).hasSize(1);
        assertThat(waits).isEmpty();
    }

    @Test
    void a_slow_gateway_is_a_timeout_and_is_not_retried() {
        gateway.stubFor(post("/v1/chat").willReturn(okJson(ANSWER).withFixedDelay(1_500)));

        assertThatThrownBy(
                        () -> client(gateway.baseUrl(), Duration.ofSeconds(1)).chat(QUESTION))
                .isInstanceOfSatisfying(
                        ModelGatewayException.class, e -> assertThat(e.kind()).isEqualTo(Kind.MODEL_TIMEOUT));
        assertThat(waits).isEmpty();
    }

    @Test
    void an_unreachable_gateway_is_retried_then_reported() {
        // Nothing listens on port 9.
        assertThatThrownBy(() ->
                        client("http://127.0.0.1:9", Duration.ofSeconds(1)).chat(QUESTION))
                .isInstanceOfSatisfying(
                        ModelGatewayException.class, e -> assertThat(e.kind()).isEqualTo(Kind.GATEWAY_UNREACHABLE));
        assertThat(waits).hasSize(2);
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder problem(int status, String type) {
        return aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/problem+json")
                .withBody("{\"type\":\"urn:ai-gateway:problem:" + type + "\",\"title\":\"A title\",\"status\":" + status
                        + ",\"detail\":\"some detail\"}");
    }
}
