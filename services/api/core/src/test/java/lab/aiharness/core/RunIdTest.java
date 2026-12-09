package lab.aiharness.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class RunIdTest {

    @ParameterizedTest
    @ValueSource(strings = {"run-1", "RUN_2026_12_09", "a"})
    void acceptsTheGatewaysFormat(String value) {
        assertThat(new RunId(value).value()).isEqualTo(value);
    }

    @ParameterizedTest
    @MethodSource("invalidIds")
    void rejectsAnythingElse(String value) {
        assertThatThrownBy(() -> new RunId(value))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("1 to 64 letters");
    }

    static Stream<String> invalidIds() {
        return Stream.of("", "has space", "dots.not.allowed", "ünicode", "a".repeat(65));
    }

    @Test
    void isAValue() {
        assertThat(new RunId("run-1")).isEqualTo(new RunId("run-1")).hasToString("run-1");
    }
}
