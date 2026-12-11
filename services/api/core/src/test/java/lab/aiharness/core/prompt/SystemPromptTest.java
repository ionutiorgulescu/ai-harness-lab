package lab.aiharness.core.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

class SystemPromptTest {

    @Test
    void loads_the_research_prompt_from_its_versioned_file() {
        SystemPrompt prompt = SystemPrompt.researchAgent();

        assertThat(prompt.id()).isEqualTo("research-agent@v5");
        assertThat(prompt.text())
                .startsWith("You are an equity research assistant")
                .contains("Never")
                .contains("run_python")
                .doesNotEndWith("\n");
        assertThat(prompt.placeholders()).containsExactly("today", "market_data");
    }

    @Test
    void used_versions_stay_loadable() {
        assertThat(SystemPrompt.load("research-agent", 1).placeholders()).isEmpty();
        assertThat(SystemPrompt.load("research-agent", 2).placeholders()).containsExactly("today", "market_data");
    }

    @Test
    void fill_replaces_every_placeholder_and_keeps_the_version() {
        SystemPrompt filled = SystemPrompt.researchAgent()
                .fill(Map.of("today", "2026-12-10", "market_data", "The data covers 2016 to $2026."));

        assertThat(filled.id()).isEqualTo("research-agent@v5");
        assertThat(filled.placeholders()).isEmpty();
        assertThat(filled.text())
                .contains("Today is 2026-12-10.")
                .contains("The data covers 2016 to $2026.") // a $ in a value stays a $
                .doesNotContain("{{");
    }

    @Test
    void fill_needs_exactly_the_placeholders() {
        SystemPrompt prompt = new SystemPrompt("p", 1, "Today is {{today}}.");

        assertThatThrownBy(() -> prompt.fill(Map.of()))
                .hasMessage("Prompt p@v1 needs values for [today]; it has no placeholders []");
        assertThatThrownBy(() -> prompt.fill(Map.of("today", "x", "tomorrow", "y")))
                .hasMessage("Prompt p@v1 needs values for []; it has no placeholders [tomorrow]");
    }

    @Test
    void a_missing_version_fails_with_where_it_looked() {
        assertThatThrownBy(() -> SystemPrompt.load("research-agent", 99))
                .hasMessage("No prompt research-agent v99 (looked for /prompts/research-agent-v99.md)");
    }

    @Test
    void names_and_versions_are_checked() {
        assertThatThrownBy(() -> SystemPrompt.load("../secrets", 1)).hasMessageContaining("lowercase letters");
        assertThatThrownBy(() -> new SystemPrompt("research-agent", 0, "text")).hasMessageContaining("start at 1");
    }
}
