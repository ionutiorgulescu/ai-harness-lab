package lab.aiharness.core.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** The tools offered to the model in one run. Names are unique, as the gateway requires. */
public final class Toolbox {

    private final Map<String, Tool> tools;

    private Toolbox(Map<String, Tool> tools) {
        this.tools = tools;
    }

    public static Toolbox of(List<? extends Tool> tools) {
        Map<String, Tool> byName = new LinkedHashMap<>();
        for (Tool tool : tools) {
            if (byName.putIfAbsent(tool.name(), tool) != null) {
                throw new IllegalArgumentException("Two tools are named '" + tool.name() + "'");
            }
        }
        return new Toolbox(byName);
    }

    public static Toolbox of(Tool... tools) {
        return of(List.of(tools));
    }

    public Optional<Tool> find(String name) {
        return Optional.ofNullable(tools.get(name));
    }

    /** What the model is told about the tools, in the order they were given. */
    public List<ToolSpec> specs() {
        return tools.values().stream().map(Tool::spec).toList();
    }
}
