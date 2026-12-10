package lab.aiharness.core.gateway;

import static java.util.Objects.requireNonNull;

/**
 * The model call failed. Unchecked, like every exception in this codebase: callers that can do
 * something about it catch it, the rest let it travel up (ADR 0012).
 */
public final class ModelGatewayException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final Kind kind;

    public ModelGatewayException(Kind kind, String message) {
        super(message);
        this.kind = requireNonNull(kind, "kind");
    }

    public ModelGatewayException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = requireNonNull(kind, "kind");
    }

    public Kind kind() {
        return kind;
    }

    /** Why it failed: one kind per problem type in the gateway's contract, plus network failures. */
    public enum Kind {
        MODEL_NOT_FOUND(false),
        MODEL_UNAVAILABLE(true),
        // A timeout has already used the whole time limit; retrying would overrun the run's own.
        MODEL_TIMEOUT(false),
        MODEL_ERROR(false),
        CONTEXT_OVERFLOW(false),
        INVALID_REQUEST(false),
        GATEWAY_UNREACHABLE(true);

        private final boolean retryable;

        Kind(boolean retryable) {
            this.retryable = retryable;
        }

        /** Whether sending the same request again soon is worth it: failures that come back quickly. */
        public boolean retryable() {
            return retryable;
        }
    }
}
