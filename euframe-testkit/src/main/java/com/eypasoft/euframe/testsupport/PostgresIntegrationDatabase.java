package com.eypasoft.euframe.testsupport;

import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import javax.sql.DataSource;

/**
 * Shared disposable PostgreSQL used by JDBC integration tests.
 *
 * <p>Each Maven test JVM starts one isolated PostgreSQL 16 container and initializes it from a
 * schema-only snapshot of the current formal EUFrame database. Tests never read or mutate a
 * developer database and require no environment-variable opt-in.</p>
 */
public final class PostgresIntegrationDatabase {
    private static final DockerImageName IMAGE = DockerImageName.parse("postgres:16-alpine");
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(IMAGE)
            .withDatabaseName("euframe_integration")
            .withUsername("euframe_test")
            .withPassword("euframe_test")
            .withInitScript("euframe-integration-schema.sql");

    private static volatile DataSource dataSource;

    private PostgresIntegrationDatabase() {
    }

    public static DataSource dataSource() {
        DataSource current = dataSource;
        if (current != null) return current;
        synchronized (PostgresIntegrationDatabase.class) {
            if (dataSource == null) {
                POSTGRES.start();
                PGSimpleDataSource configured = new PGSimpleDataSource();
                configured.setUrl(POSTGRES.getJdbcUrl());
                configured.setUser(POSTGRES.getUsername());
                configured.setPassword(POSTGRES.getPassword());
                dataSource = configured;
            }
            return dataSource;
        }
    }
}
