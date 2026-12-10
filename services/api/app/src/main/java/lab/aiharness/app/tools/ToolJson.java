package lab.aiharness.app.tools;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import lab.aiharness.app.json.JsonValues;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonNull;
import lab.aiharness.core.json.JsonNumber;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.json.JsonString;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Small helpers to write tool results and schemas. */
final class ToolJson {

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private ToolJson() {}

    /** A JSON object written as text: tool schemas read best as plain JSON. */
    static JsonObject object(String json) {
        return JsonValues.toCoreObject(JSON.readValue(json, Object.class));
    }

    static Json text(@Nullable String value) {
        return value == null ? JsonNull.INSTANCE : new JsonString(value);
    }

    /** An amount as stored, every digit kept. */
    static Json number(@Nullable BigDecimal value) {
        return value == null ? JsonNull.INSTANCE : new JsonNumber(value.stripTrailingZeros());
    }

    /** A price for reading: two decimals, like a quote. Calculations use the stored value. */
    static Json price(@Nullable BigDecimal value) {
        return value == null ? JsonNull.INSTANCE : new JsonNumber(value.setScale(2, RoundingMode.HALF_EVEN));
    }

    static Json number(@Nullable Long value) {
        return value == null ? JsonNull.INSTANCE : JsonNumber.of(value);
    }

    static Json time(@Nullable OffsetDateTime value) {
        return value == null
                ? JsonNull.INSTANCE
                : new JsonString(value.withOffsetSameInstant(ZoneOffset.UTC).format(DateTimeFormatter.ISO_INSTANT));
    }
}
