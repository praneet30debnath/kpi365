package com.kpi365.support;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Map;

/**
 * Starts one Postgres container for the whole test run and points both datasources at it.
 * The app role is pre-created so the default (non-superuser) datasource can connect before
 * Flyway runs; the V2 migration creates it only if missing.
 */
public class PostgresTestResource implements QuarkusTestResourceLifecycleManager {

    public static final String APP_PASSWORD = "apppass";

    private PostgreSQLContainer container;

    @Override
    public Map<String, String> start() {
        container = new PostgreSQLContainer("postgres:18-alpine")
                .withDatabaseName("kpi365")
                .withUsername("postgres")
                .withPassword("postgres");
        container.start();

        try (Connection c = DriverManager.getConnection(container.getJdbcUrl(), container.getUsername(), container.getPassword());
             Statement s = c.createStatement()) {
            s.execute("CREATE ROLE kpi365_app LOGIN PASSWORD '" + APP_PASSWORD + "' NOSUPERUSER NOBYPASSRLS");
        } catch (Exception e) {
            throw new IllegalStateException("Could not create kpi365_app role", e);
        }

        return Map.of(
                "quarkus.datasource.jdbc.url", container.getJdbcUrl(),
                "quarkus.datasource.migration.jdbc.url", container.getJdbcUrl(),
                "quarkus.datasource.migration.username", container.getUsername(),
                "quarkus.datasource.migration.password", container.getPassword(),
                "KPI365_APP_DB_PASSWORD", APP_PASSWORD);
    }

    @Override
    public void stop() {
        if (container != null) {
            container.stop();
        }
    }
}
