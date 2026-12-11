package lab.aiharness.app;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * One real Postgres for the whole test run, in Docker (Testcontainers), the same version as
 * infra/docker-compose.yml. Started on first use; Testcontainers removes it when the JVM exits.
 */
public final class TestDatabase {

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");

    private TestDatabase() {}

    private static PostgreSQLContainer started() {
        synchronized (POSTGRES) {
            if (!POSTGRES.isRunning()) {
                POSTGRES.start();
            }
        }
        return POSTGRES;
    }

    /**
     * For {@code @DynamicPropertySource}: points the app's datasource at the container, with market
     * data offline. A test of fetching turns it back on, with a fake download.
     */
    public static void register(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> started().getJdbcUrl());
        registry.add("spring.datasource.username", () -> started().getUsername());
        registry.add("spring.datasource.password", () -> started().getPassword());
        registry.add("harness.market-data.live", () -> "false"); // tests never reach Yahoo
    }

    /** The same, as command-line arguments for tests that start the app themselves. */
    public static String[] arguments() {
        PostgreSQLContainer postgres = started();
        return new String[] {
            "--spring.datasource.url=" + postgres.getJdbcUrl(),
            "--spring.datasource.username=" + postgres.getUsername(),
            "--spring.datasource.password=" + postgres.getPassword(),
            "--harness.market-data.live=false" // tests never reach Yahoo
        };
    }

    /** A plain JDBC connection, for tests that check the database from outside the app. */
    public static Connection connection() throws SQLException {
        PostgreSQLContainer postgres = started();
        return DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }
}
