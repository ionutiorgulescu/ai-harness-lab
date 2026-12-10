package lab.aiharness.core.prompt;

import static java.util.Objects.requireNonNull;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * A system prompt with a name and a version. Prompts live in {@code resources/prompts} as
 * {@code <name>-v<version>.md} and are never edited once used: a change is a new version, like a
 * database migration. Every run records the version it used, so results stay comparable.
 */
public record SystemPrompt(String name, int version, String text) {

    private static final Pattern NAME = Pattern.compile("[a-z0-9-]+");

    public SystemPrompt {
        checkNameAndVersion(name, version);
        requireNonNull(text, "text");
        if (text.isBlank()) {
            throw new IllegalArgumentException("Prompt " + name + " v" + version + " is empty");
        }
    }

    /** The prompt agents use for equity research questions. */
    public static SystemPrompt researchAgent() {
        return load("research-agent", 1);
    }

    /**
     * Reads {@code prompts/<name>-v<version>.md} from the classpath.
     *
     * @throws IllegalArgumentException if there is no such prompt
     */
    public static SystemPrompt load(String name, int version) {
        checkNameAndVersion(name, version); // before the name becomes part of a path
        String path = "/prompts/" + name + "-v" + version + ".md";
        try (InputStream in = SystemPrompt.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalArgumentException("No prompt " + name + " v" + version + " (looked for " + path + ")");
            }
            return new SystemPrompt(name, version, new String(in.readAllBytes(), StandardCharsets.UTF_8).strip());
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read " + path, e);
        }
    }

    private static void checkNameAndVersion(String name, int version) {
        if (!NAME.matcher(name).matches()) {
            throw new IllegalArgumentException(
                    "A prompt name is lowercase letters, digits and '-'; got '" + name + "'");
        }
        if (version < 1) {
            throw new IllegalArgumentException("Prompt versions start at 1; got " + version);
        }
    }

    /** {@code research-agent@v1}: how runs and logs refer to it. */
    public String id() {
        return name + "@v" + version;
    }
}
