package lab.aiharness.app.logging;

import java.io.Console;
import java.util.Map;
import java.util.function.BooleanSupplier;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Applies the repository-wide {@code LOG_FORMAT} variable (see .env.example), the same rule as
 * the Python gateway: {@code json} writes one JSON object per line (Elastic Common Schema),
 * {@code console} writes readable text, and {@code auto} (the default) writes JSON unless the
 * output is a terminal.
 *
 * <p>It is an EnvironmentPostProcessor because it must run after the configuration is read but
 * before logging starts, earlier than any bean exists. It is registered in
 * META-INF/spring.factories.
 */
public class LogFormat implements EnvironmentPostProcessor {

    static final String STRUCTURED_FORMAT = "logging.structured.format.console";

    private final BooleanSupplier isTerminal;

    public LogFormat() {
        this(LogFormat::outputIsTerminal);
    }

    LogFormat(BooleanSupplier isTerminal) {
        this.isTerminal = isTerminal;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (useJson(environment.getProperty("LOG_FORMAT", "auto"))) {
            environment
                    .getPropertySources()
                    .addFirst(new MapPropertySource("LOG_FORMAT", Map.of(STRUCTURED_FORMAT, "ecs")));
        }
    }

    private boolean useJson(String format) {
        return switch (format) {
            case "json" -> true;
            case "console" -> false;
            case "auto" -> !isTerminal.getAsBoolean();
            default ->
                throw new IllegalArgumentException("LOG_FORMAT must be auto, json or console; got '" + format + "'");
        };
    }

    // Since Java 22 System.console() exists even when output is redirected, so isTerminal()
    // decides. Error Prone says it is never null; the JDK still documents (and NullAway checks)
    // that it can be, so the check stays.
    @SuppressWarnings("SystemConsoleNull")
    private static boolean outputIsTerminal() {
        Console console = System.console();
        return console != null && console.isTerminal();
    }
}
