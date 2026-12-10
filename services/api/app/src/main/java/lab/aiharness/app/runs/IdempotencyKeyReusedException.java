package lab.aiharness.app.runs;

/** An idempotency key sent again with a different request: it can't mean both. */
public class IdempotencyKeyReusedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public IdempotencyKeyReusedException(String key) {
        super("Idempotency key '" + key + "' was already used for a different question");
    }
}
