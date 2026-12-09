package lab.aiharness.app.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class LogFormatTest {

    @ParameterizedTest(name = "LOG_FORMAT={0}, terminal={1} -> json={2}")
    @CsvSource({
        "json,    true,  true",
        "json,    false, true",
        "console, false, false",
        "console, true,  false",
        "auto,    true,  false",
        "auto,    false, true",
    })
    void chooses_json_or_readable_logs(String format, boolean terminal, boolean json) {
        StandardEnvironment environment = environmentWith(format);

        new LogFormat(() -> terminal).postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(LogFormat.STRUCTURED_FORMAT)).isEqualTo(json ? "ecs" : null);
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void without_log_format_it_is_auto(boolean terminal) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);

        new LogFormat(() -> terminal).postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.containsProperty(LogFormat.STRUCTURED_FORMAT)).isEqualTo(!terminal);
    }

    @ParameterizedTest
    @CsvSource({"JSON", "text", "''"})
    void an_unknown_value_stops_the_start_up(String format) {
        StandardEnvironment environment = environmentWith(format);

        assertThatThrownBy(() -> new LogFormat(() -> true).postProcessEnvironment(environment, new SpringApplication()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("LOG_FORMAT must be auto, json or console");
    }

    private static StandardEnvironment environmentWith(String format) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test", Map.of("LOG_FORMAT", format)));
        return environment;
    }
}
