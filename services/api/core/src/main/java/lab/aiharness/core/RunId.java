package lab.aiharness.core;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Identifies one agent run.
 *
 * <p>Sent to the AI gateway in the {@code x-run-id} header, so it follows the gateway's rule
 * (contracts/ai-gateway.openapi.yaml): 1 to 64 letters, digits, {@code _} or {@code -}.
 * A record is an immutable value class: equals, hashCode and toString come for free.
 */
public record RunId(String value) {

    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    /** The "compact constructor": validates before the field is set, so no invalid RunId exists. */
    public RunId {
        Objects.requireNonNull(value, "value");
        if (!FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException(
                    "A run id is 1 to 64 letters, digits, '_' or '-'; got " + value.length() + " characters");
        }
    }

    @Override
    public String toString() {
        return value;
    }
}
