package lab.aiharness.app.paper;

/**
 * An order or watchlist change the account won't take (unknown ticker, not enough cash, more
 * shares than held), explained for the model, which can change its plan. Not a bug: no stack
 * trace.
 */
public final class OrderRefusedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    OrderRefusedException(String reason) {
        super(reason, null, false, false);
    }
}
