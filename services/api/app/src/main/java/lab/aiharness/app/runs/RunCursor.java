package lab.aiharness.app.runs;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.UUID;

/**
 * A place in the runs list, newest first: just after the run created at {@code createdAt} with
 * this {@code id}. Keyset pagination: a page starts after the last run the client saw, not at an
 * offset, so runs asked in the meantime don't shift the pages.
 *
 * <p>On the wire it is opaque text ({@link #encoded()}); clients send back what they were given.
 */
public record RunCursor(Instant createdAt, UUID id) {

    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    /** Postgres keeps microseconds; so does the cursor, so it compares equal to what was saved. */
    public RunCursor {
        createdAt = createdAt.truncatedTo(ChronoUnit.MICROS);
    }

    public String encoded() {
        long micros = ChronoUnit.MICROS.between(Instant.EPOCH, createdAt);
        return ENCODER.encodeToString((micros + "_" + id).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Reads a cursor this service handed out.
     *
     * @throws IllegalArgumentException if {@code text} isn't one
     */
    public static RunCursor decode(String text) {
        String[] parts = new String(DECODER.decode(text), StandardCharsets.UTF_8).split("_", -1);
        if (parts.length != 2) {
            throw new IllegalArgumentException("Not a runs cursor");
        }
        return new RunCursor(
                Instant.EPOCH.plus(Long.parseLong(parts[0]), ChronoUnit.MICROS), UUID.fromString(parts[1]));
    }
}
