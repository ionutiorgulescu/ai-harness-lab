package lab.aiharness.app.restart;

import java.io.IOException;
import java.time.Duration;
import lab.aiharness.app.ApiApplication;
import lab.aiharness.core.tool.Toolbox;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The real service, started as its own process by {@link RestartTest}, so the test can kill it
 * with SIGKILL. The same application, plus one tool with a side effect ({@link RecordTradeTool})
 * as the agent's only tool.
 */
public final class RestartTestApp {

    private RestartTestApp() {}

    public static void main(String[] args) {
        new SpringApplicationBuilder(ApiApplication.class, TradeTools.class)
                // This process runs from the test classpath: keep the tests' own configurations
                // (scripted models and the like) out of its component scan.
                .initializers(context -> context.getBeanFactory()
                        .registerSingleton("skipTestConfigurations", new SkipTestConfigurations()))
                .run(args);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TradeTools {

        @Bean
        @Primary
        Toolbox tradeTools(JdbcClient jdbc, Environment environment) {
            Duration delay = environment.getProperty("restart.broker-delay", Duration.class, Duration.ZERO);
            return Toolbox.of(new RecordTradeTool(jdbc, delay));
        }
    }

    /** What Spring Boot's tests skip in a scan: test configurations and test classes. */
    static final class SkipTestConfigurations extends TypeExcludeFilter {
        @Override
        public boolean match(MetadataReader reader, MetadataReaderFactory factory) throws IOException {
            String name = reader.getClassMetadata().getClassName();
            return reader.getAnnotationMetadata().hasAnnotation(TestConfiguration.class.getName())
                    || name.endsWith("Test")
                    || name.contains("Test$");
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof SkipTestConfigurations;
        }

        @Override
        public int hashCode() {
            return SkipTestConfigurations.class.hashCode();
        }
    }
}
