package lab.aiharness.app.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Arrays;
import java.util.stream.Stream;
import lab.aiharness.app.ApiApplication;
import lab.aiharness.app.TestDatabase;
import lab.aiharness.app.gateway.HttpModelGateway;
import lab.aiharness.core.gateway.ModelGateway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/** Starts the application (without a web server) with given properties. */
class GatewayPropertiesTest {

    @Test
    void defaults_point_at_the_local_gateway() {
        try (ConfigurableApplicationContext context = start()) {
            GatewayProperties gateway = context.getBean(GatewayProperties.class);

            assertThat(gateway.baseUrl()).isEqualTo("http://127.0.0.1:8100");
            assertThat(gateway.timeout()).isEqualTo(Duration.ofSeconds(330));
            assertThat(gateway.retries()).isEqualTo(2);
            assertThat(gateway.retryBackoff()).isEqualTo(Duration.ofMillis(500));
            // The agent loop asks for core's port and gets the HTTP adapter.
            assertThat(context.getBean(ModelGateway.class)).isInstanceOf(HttpModelGateway.class);
        }
    }

    @Test
    void environment_variables_override_the_defaults() {
        try (ConfigurableApplicationContext context = start("AI_GATEWAY_PORT=9100", "harness.gateway.timeout=5s")) {
            GatewayProperties gateway = context.getBean(GatewayProperties.class);

            assertThat(gateway.baseUrl()).isEqualTo("http://127.0.0.1:9100");
            assertThat(gateway.timeout()).isEqualTo(Duration.ofSeconds(5));
        }
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "harness.gateway.base-url=127.0.0.1:8100 | harness.gateway.base-url | must be http(s)://host[:port]",
                "harness.gateway.base-url=http://host/v1 | harness.gateway.base-url | must be http(s)://host[:port]",
                "harness.gateway.timeout=0s              | harness.gateway.timeout  | must be longer than or equal to 1 second",
                "harness.gateway.retries=9               | harness.gateway.retries  | must be less than or equal to 5",
            })
    void an_invalid_value_stops_the_start_up_and_names_the_property(String property, String name, String message) {
        assertThatThrownBy(() -> start(property).close())
                .hasStackTraceContaining("Binding validation errors on harness.gateway")
                .hasStackTraceContaining(name.replace("harness.gateway.", ""))
                .hasStackTraceContaining(message);
    }

    /** Properties go in as command-line arguments: like environment variables, they win over application.yaml. */
    private static ConfigurableApplicationContext start(String... properties) {
        String[] args = Stream.concat(
                        Arrays.stream(properties).map(property -> "--" + property),
                        Arrays.stream(TestDatabase.arguments()))
                .toArray(String[]::new);
        return new SpringApplicationBuilder(ApiApplication.class)
                .web(WebApplicationType.NONE)
                .run(args);
    }
}
