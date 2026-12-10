package lab.aiharness.core.tool;

import static java.util.Objects.requireNonNull;

/**
 * What a tool knows about the call it is serving.
 *
 * @param idempotencyKey the same on every try of this call, and different for every other call:
 *     the run's id and the model's call id. A run resumed after a crash may run a call again (the
 *     process died before its result was saved); a tool with side effects uses the key to do its
 *     work once, e.g. {@code insert ... on conflict (idempotency_key) do nothing}.
 */
public record ToolContext(String idempotencyKey) {

    public ToolContext {
        requireNonNull(idempotencyKey, "idempotencyKey");
        if (idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("An idempotency key can't be blank");
        }
    }
}
