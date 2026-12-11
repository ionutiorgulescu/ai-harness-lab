package lab.aiharness.app.marketdata;

import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * News headlines are third-party text: wherever one is shown (to the model, or in the console), it
 * is first made one line of plain visible text. Control characters and invisible format ones
 * (zero-width, text direction) can hide or reorder text, so they go; length is capped.
 */
public final class Headlines {

    public static final int MAX_LENGTH = 300;

    private static final Pattern HIDDEN = Pattern.compile("[\\p{Cc}\\p{Cf}]");

    private static final Pattern SPACES = Pattern.compile("\\s+");

    /** The ids a feed gives articles: short and plain, so they are safe to hand back and forth. */
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9-]{1,64}");

    private Headlines() {}

    /** One line of plain visible text, at most {@value #MAX_LENGTH} characters. */
    public static @Nullable String clean(@Nullable String text) {
        if (text == null) {
            return null;
        }
        String visible = SPACES.matcher(HIDDEN.matcher(text).replaceAll(" "))
                .replaceAll(" ")
                .strip();
        if (visible.codePointCount(0, visible.length()) <= MAX_LENGTH) {
            return visible;
        }
        return visible.substring(0, visible.offsetByCodePoints(0, MAX_LENGTH - 1)) + "…"; // never splits a character
    }

    /** Whether an article id is plain enough to pass on (to the model, and back in a request). */
    public static boolean plainId(String id) {
        return ID.matcher(id).matches();
    }
}
