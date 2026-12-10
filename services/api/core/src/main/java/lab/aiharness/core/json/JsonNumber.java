package lab.aiharness.core.json;

import static java.util.Objects.requireNonNull;

import java.math.BigDecimal;

/**
 * A JSON number. BigDecimal keeps it exact: a price of 0.1 stays 0.1, and large integers don't
 * lose digits the way a double would.
 */
public record JsonNumber(BigDecimal value) implements Json {

    public JsonNumber {
        requireNonNull(value, "value");
    }

    public static JsonNumber of(long value) {
        return new JsonNumber(BigDecimal.valueOf(value));
    }

    /** Rejects NaN and infinity: JSON has no way to write them. */
    public static JsonNumber of(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("JSON numbers are finite; got " + value);
        }
        return new JsonNumber(BigDecimal.valueOf(value));
    }
}
