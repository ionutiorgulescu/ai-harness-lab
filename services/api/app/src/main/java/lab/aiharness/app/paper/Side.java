package lab.aiharness.app.paper;

import java.util.Locale;

/** Buy or sell, written in lower case on the wire and in the database. */
public enum Side {
    BUY,
    SELL;

    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }

    static Side of(String wire) {
        return valueOf(wire.toUpperCase(Locale.ROOT));
    }
}
