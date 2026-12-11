package lab.aiharness.core.tool;

import static java.util.Objects.requireNonNull;

import java.util.Optional;
import java.util.UUID;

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

    /**
     * The run this call belongs to: the id in front of the key ({@code <run id>:<call id>}, as
     * {@code RunRequest} builds it). Empty for a call made outside a stored run.
     */
    public Optional<String> runId() {
        int colon = idempotencyKey.indexOf(':');
        if (colon <= 0) {
            return Optional.empty();
        }
        try {
            return Optional.of(
                    UUID.fromString(idempotencyKey.substring(0, colon)).toString());
        } catch (IllegalArgumentException e) {
            return Optional.empty(); // no run id in front
        }
    }
}
