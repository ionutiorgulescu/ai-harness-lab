package lab.aiharness.core.gateway;

import org.jspecify.annotations.Nullable;

/**
 * Sampling options. A null value means "the gateway's default".
 *
 * @param temperature 0 to 2; lower is more repeatable
 * @param maxTokens upper bound on the reply's tokens
 * @param seed makes sampling repeatable (evals)
 * @param think ask a reasoning model to think first
 */
public record ModelOptions(
        @Nullable Double temperature,
        @Nullable Integer maxTokens,
        @Nullable Integer seed,
        boolean think) {

    public static final ModelOptions DEFAULTS = new ModelOptions(null, null, null, false);

    public ModelOptions {
        if (temperature != null && (temperature < 0 || temperature > 2)) {
            throw new IllegalArgumentException("temperature must be 0 to 2; got " + temperature);
        }
        if (maxTokens != null && maxTokens < 1) {
            throw new IllegalArgumentException("maxTokens must be at least 1; got " + maxTokens);
        }
    }
}
