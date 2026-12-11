package lab.aiharness.app.restart;

import java.time.Duration;
import lab.aiharness.app.json.JsonValues;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.json.JsonString;
import lab.aiharness.core.tool.SideEffect;
import lab.aiharness.core.tool.Tool;
import lab.aiharness.core.tool.ToolContext;
import lab.aiharness.core.tool.ToolResult;
import lab.aiharness.core.tool.ToolSpec;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * A tool with a side effect, standing in for paper trading (block 4.2): it records a trade, then
 * waits for a slow "broker". Recording is keyed by the call's idempotency key, so a call run again
 * after a crash records nothing new and says so.
 */
final class RecordTradeTool implements Tool {

    private static final ToolSpec SPEC = new ToolSpec(
            "record_trade",
            "Records a paper trade.",
            JsonValues.toCoreObject(JsonMapper.builder().build().readValue("""
                    {"type": "object",
                     "properties": {"symbol": {"type": "string"}, "quantity": {"type": "integer"}},
                     "required": ["symbol", "quantity"], "additionalProperties": false}
                    """, Object.class)),
            SideEffect.MONEY);

    private final JdbcClient jdbc;
    private final Duration brokerDelay;

    RecordTradeTool(JdbcClient jdbc, Duration brokerDelay) {
        this.jdbc = jdbc;
        this.brokerDelay = brokerDelay;
        jdbc.sql("""
                        create table if not exists test_trades (
                            idempotency_key text primary key,
                            symbol text not null,
                            quantity integer not null,
                            recorded_at timestamptz not null default clock_timestamp())
                        """).update();
    }

    @Override
    public ToolSpec spec() {
        return SPEC;
    }

    @Override
    public ToolResult execute(JsonObject arguments) {
        throw new UnsupportedOperationException("record_trade needs its call's idempotency key");
    }

    @Override
    public ToolResult execute(JsonObject arguments, ToolContext context) {
        int inserted = jdbc.sql("""
                        insert into test_trades (idempotency_key, symbol, quantity)
                        values (:key, :symbol, :quantity)
                        on conflict (idempotency_key) do nothing
                        """)
                .param("key", context.idempotencyKey())
                .param("symbol", ((JsonString) arguments.get("symbol").orElseThrow()).value())
                .param(
                        "quantity",
                        Integer.parseInt(arguments.get("quantity").orElseThrow().write()))
                .update();
        try {
            Thread.sleep(brokerDelay); // the broker confirms slowly: a crash can land here
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return ToolResult.success(JsonObject.builder()
                .put("recorded", inserted == 1)
                .put("note", inserted == 1 ? "new trade" : "already recorded by an earlier try")
                .build());
    }
}
