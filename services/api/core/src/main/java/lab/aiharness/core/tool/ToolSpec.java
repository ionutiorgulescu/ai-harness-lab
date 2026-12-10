package lab.aiharness.core.tool;

import static java.util.Objects.requireNonNull;

import java.util.Optional;
import java.util.regex.Pattern;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.json.JsonString;

/**
 * What the model sees of a tool: its name, what it does, and a JSON Schema for its arguments.
 * Checked here against the gateway contract's rules, so a bad tool fails at start-up rather than
 * on its first model call.
 *
 * @param parameters a JSON Schema (draft 2020-12) describing an object
 * @param effect what calling the tool changes; the model isn't told, the policy is
 */
public record ToolSpec(String name, String description, JsonObject parameters, SideEffect effect) {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    public ToolSpec {
        if (!NAME.matcher(name).matches()) {
            throw new IllegalArgumentException(
                    "A tool name is 1 to 64 letters, digits, '_' or '-'; got '" + name + "'");
        }
        requireNonNull(description, "description");
        if (description.isBlank() || description.length() > 2000) {
            throw new IllegalArgumentException("Tool '" + name + "': the description must be 1 to 2000 characters");
        }
        if (!parameters.get("type").equals(Optional.of(new JsonString("object")))) {
            throw new IllegalArgumentException(
                    "Tool '" + name + "': the parameters schema must describe an object (\"type\": \"object\")");
        }
        requireNonNull(effect, "effect");
    }

    /** A tool that only reads. */
    public ToolSpec(String name, String description, JsonObject parameters) {
        this(name, description, parameters, SideEffect.NONE);
    }
}
