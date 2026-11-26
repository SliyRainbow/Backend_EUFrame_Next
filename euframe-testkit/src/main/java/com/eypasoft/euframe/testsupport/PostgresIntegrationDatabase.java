package com.eypasoft.euframe.testsupport;

import org.postgresql.ds.PGSimpleDataSource;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import javax.sql.DataSource;

/**
 * Shared disposable PostgreSQL used by JDBC integration tests.
 *
 * <p>Each Maven test JVM starts one isolated PostgreSQL container from the shared image baseline and initializes it from a
 * schema-and-seed snapshot generated from formal Flyway migrations. Tests never read or mutate a
 * developer database and require no environment-variable opt-in.</p>
 */
public final class PostgresIntegrationDatabase {
    private static final DockerImageName IMAGE = DockerImageName.parse(PostgresTestImage.NAME);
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
                HikariConfig poolConfig = new HikariConfig();
                poolConfig.setDataSource(configured);
                poolConfig.setPoolName("euframe-integration");
                poolConfig.setMaximumPoolSize(16);
                poolConfig.setMinimumIdle(2);
                poolConfig.setConnectionTimeout(10_000);
                HikariDataSource pool = new HikariDataSource(poolConfig);
                Runtime.getRuntime().addShutdownHook(new Thread(pool::close, "euframe-integration-pool-close"));
                dataSource = pool;
            }
            return dataSource;
        }
    }
}
