package dev.anubhav.ledgerline;

import javax.sql.DataSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base class for tests that need the real database. By default it starts Postgres 16 in a
 * container with Testcontainers (this is what CI runs). On a machine without Docker, set
 * LEDGERLINE_TEST_JDBC_URL (and LEDGERLINE_TEST_ADMIN_USER) to use an existing Postgres.
 *
 * <p>Never H2: an in-memory imitation would not have row-level security, deferred constraint
 * triggers, or Postgres's locking behaviour, which are exactly what these tests check.
 */
@SpringBootTest
public abstract class IntegrationTest {
    protected static final String APP_PASSWORD = "app-test-password";
    private static final PostgreSQLContainer POSTGRES;
    protected static final String JDBC_URL;
    protected static final String ADMIN_USER;
    protected static final String ADMIN_PASSWORD;

    static {
        String local = System.getenv("LEDGERLINE_TEST_JDBC_URL");
        if (local != null && !local.isBlank()) {
            POSTGRES = null;
            JDBC_URL = local;
            ADMIN_USER = System.getenv().getOrDefault("LEDGERLINE_TEST_ADMIN_USER", System.getProperty("user.name"));
            ADMIN_PASSWORD = System.getenv().getOrDefault("LEDGERLINE_TEST_ADMIN_PASSWORD", "");
        } else {
            // Started once per JVM and shared by every test class; Testcontainers' Ryuk
            // container removes it when the JVM exits.
            POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
            POSTGRES.start();
            JDBC_URL = POSTGRES.getJdbcUrl();
            ADMIN_USER = POSTGRES.getUsername();
            ADMIN_PASSWORD = POSTGRES.getPassword();
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        r.add("spring.flyway.url", () -> JDBC_URL);
        r.add("spring.flyway.user", () -> ADMIN_USER);
        r.add("spring.flyway.password", () -> ADMIN_PASSWORD);
        r.add("spring.flyway.placeholders.appPassword", () -> APP_PASSWORD);
        r.add("spring.datasource.url", () -> JDBC_URL);
        r.add("spring.datasource.username", () -> "ledgerline_app");
        r.add("spring.datasource.password", () -> APP_PASSWORD);
    }

    /** A connection as the application role, outside Spring, for raw-SQL attack tests. */
    protected static JdbcTemplate appJdbc() {
        return new JdbcTemplate(dataSource("ledgerline_app", APP_PASSWORD));
    }

    /** The schema owner: bypasses RLS. Only used to look at what really is in the tables. */
    protected static JdbcTemplate adminJdbc() {
        return new JdbcTemplate(dataSource(ADMIN_USER, ADMIN_PASSWORD));
    }

    /**
     * No pool: each operation opens a connection and closes it. A pooled data source per call
     * would leak connections until Postgres refuses new clients.
     */
    private static DataSource dataSource(String user, String password) {
        return new DriverManagerDataSource(JDBC_URL, user, password);
    }
}
