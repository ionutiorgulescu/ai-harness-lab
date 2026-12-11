package lab.aiharness.core.prompt;

import static java.util.Objects.requireNonNull;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A system prompt with a name and a version. Prompts live in {@code resources/prompts} as
 * {@code <name>-v<version>.md} and are never edited once used: a change is a new version, like a
 * database migration. Every run records the version it used, so results stay comparable.
 *
 * <p>A prompt may hold placeholders, {@code {{name}}}, for what changes per run (today's date,
 * the data's range). {@link #fill} replaces them; a run refuses a prompt that still has any.
 */
public record SystemPrompt(String name, int version, String text) {

    private static final Pattern NAME = Pattern.compile("[a-z0-9-]+");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{([a-z_]+)}}");

    public SystemPrompt {
        checkNameAndVersion(name, version);
        requireNonNull(text, "text");
        if (text.isBlank()) {
            throw new IllegalArgumentException("Prompt " + name + " v" + version + " is empty");
        }
    }

    /** The prompt agents use for equity research questions. */
    public static SystemPrompt researchAgent() {
        return load("research-agent", 5);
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

    /** The names of the placeholders still in the text, in order of first appearance. */
    public Set<String> placeholders() {
        Set<String> names = new LinkedHashSet<>();
        PLACEHOLDER.matcher(text).results().forEach(match -> names.add(match.group(1)));
        return names;
    }

    /**
     * The same prompt, same name and version, with every placeholder replaced.
     *
     * @throws IllegalArgumentException if a placeholder has no value, or a value no placeholder
     */
    public SystemPrompt fill(Map<String, String> values) {
        Set<String> wanted = placeholders();
        if (!wanted.equals(values.keySet())) {
            Set<String> missing = new TreeSet<>(wanted);
            missing.removeAll(values.keySet());
            Set<String> unknown = new TreeSet<>(values.keySet());
            unknown.removeAll(wanted);
            throw new IllegalArgumentException(
                    "Prompt " + id() + " needs values for " + missing + "; it has no placeholders " + unknown);
        }
        String filled =
                PLACEHOLDER.matcher(text).replaceAll(match -> Matcher.quoteReplacement(values.get(match.group(1))));
        return new SystemPrompt(name, version, filled);
    }

    /** {@code research-agent@v1}: how runs and logs refer to it. */
    public String id() {
        return name + "@v" + version;
    }
}
