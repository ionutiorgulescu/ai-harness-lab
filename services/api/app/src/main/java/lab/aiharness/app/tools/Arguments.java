package lab.aiharness.app.tools;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import lab.aiharness.app.marketdata.LiveMarketData;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonNull;
import lab.aiharness.core.json.JsonNumber;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.json.JsonString;
import org.jspecify.annotations.Nullable;

/**
 * Reads a tool call's arguments. The gateway has already checked them against the tool's
 * schema; these checks catch what a schema can't (a date that doesn't exist) and keep a tool
 * safe if a call ever arrives unchecked.
 */
final class Arguments {

    private final JsonObject values;
    private final @Nullable String runId;
    private LiveMarketData.@Nullable Checked checked;

    Arguments(JsonObject values) {
        this(values, null);
    }

    /** {@code runId}: the run the call belongs to, null outside one. */
    Arguments(JsonObject values, @Nullable String runId) {
        this.values = values;
        this.runId = runId;
    }

    @Nullable String runId() {
        return runId;
    }

    /** What the call's ticker check found, for the result: null if it checked none. */
    LiveMarketData.@Nullable Checked checked() {
        return checked;
    }

    void checked(LiveMarketData.Checked checked) {
        this.checked = checked;
    }

    /** Whether the call gave {@code name} at all (a JSON null counts as not given). */
    boolean has(String name) {
        return values.get(name).filter(value -> !(value instanceof JsonNull)).isPresent();
    }

    String string(String name) {
        Json value = values.get(name).orElseThrow(() -> new ToolProblem("'" + name + "' is required."));
        if (!(value instanceof JsonString text) || text.value().isBlank()) {
            throw new ToolProblem("'" + name + "' must be a non-empty string.");
        }
        return text.value().strip();
    }

    /** A ticker symbol, upper-cased: the model may write "aapl". */
    String symbol() {
        return string("symbol").toUpperCase(Locale.ROOT);
    }

    LocalDate date(String name) {
        String text = string(name);
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            throw new ToolProblem("'" + name + "' must be a date like 2023-01-31, not '" + text + "'.");
        }
    }

    int integer(String name, int fallback, int min, int max) {
        return values.get(name).isEmpty() ? fallback : integer(name, min, max);
    }

    /** A required whole number from {@code min} to {@code max}. */
    int integer(String name, int min, int max) {
        Json value = values.get(name).orElseThrow(() -> new ToolProblem("'" + name + "' is required."));
        if (value instanceof JsonNumber number) {
            BigDecimal n = number.value();
            if (n.stripTrailingZeros().scale() <= 0
                    && n.compareTo(BigDecimal.valueOf(min)) >= 0
                    && n.compareTo(BigDecimal.valueOf(max)) <= 0) {
                return n.intValueExact();
            }
        }
        throw new ToolProblem("'" + name + "' must be a whole number from " + min + " to " + max + ".");
    }
}
