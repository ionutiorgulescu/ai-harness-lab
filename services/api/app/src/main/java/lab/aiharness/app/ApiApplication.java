package lab.aiharness.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Entry point of the Java service: NestJS's {@code main.ts} and root module in one.
 *
 * <p>{@code @SpringBootApplication} turns on auto-configuration (Tomcat, Actuator and validation
 * are set up because their starters are on the classpath) and scans this package and below for
 * beans. {@code @ConfigurationPropertiesScan} finds the typed configuration records.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class ApiApplication {

    public static void main(String[] args) {
        SpringApplication.run(ApiApplication.class, args);
    }
}
