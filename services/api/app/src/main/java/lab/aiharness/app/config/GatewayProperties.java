package lab.aiharness.app.config;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * How to reach the Python model gateway: {@code harness.gateway.*} in application.yaml.
 *
 * <p>Bound and validated at start-up. An invalid value stops the application before it serves
 * anything (fail fast), with an error that names the property.
 *
 * @param baseUrl the gateway's base URL, e.g. {@code http://127.0.0.1:8100}
 * @param timeout how long one gateway call may take
 */
@ConfigurationProperties("harness.gateway")
@Validated
public record GatewayProperties(
        @NotNull @Pattern(regexp = "https?://[^/\\s]+/?", message = "must be http(s)://host[:port]")
        String baseUrl,

        @NotNull @DurationMin(seconds = 1) Duration timeout) {}
