package lab.aiharness.core.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SystemPromptTest {

    @Test
    void loads_the_research_prompt_from_its_versioned_file() {
        SystemPrompt prompt = SystemPrompt.researchAgent();

        assertThat(prompt.id()).isEqualTo("research-agent@v1");
        assertThat(prompt.text())
                .startsWith("You are an equity research assistant")
                .contains("Never")
                .doesNotEndWith("\n");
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
