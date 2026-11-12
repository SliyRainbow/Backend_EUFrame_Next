package com.eypasoft.euframe.config;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class DatabaseStartupLoggerTest {

    @Test
    void reportsActualConnectionDefaultsAndPoolSettingsWithoutExposingUrlParameters(CapturedOutput output) throws Exception {
        PGSimpleDataSource postgres = PostgresIntegrationDatabase.dataSource().unwrap(PGSimpleDataSource.class);
        String jdbcUrl = postgres.getURL().split("\\?", 2)[0];
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(jdbcUrl + "?ApplicationName=private-connection-marker&password=" + postgres.getPassword());
        config.setUsername(postgres.getUser());
        config.setPoolName("startup-diagnostics-test");
        config.setMinimumIdle(1);
        config.setMaximumPoolSize(3);
        config.setAutoCommit(false);
        config.setTransactionIsolation("TRANSACTION_REPEATABLE_READ");

        try (HikariDataSource pool = new HikariDataSource(config)) {
            String databaseVersion;
            String driverVersion;
            try (Connection connection = pool.getConnection()) {
                databaseVersion = connection.getMetaData().getDatabaseProductVersion();
                driverVersion = connection.getMetaData().getDriverVersion();
            }

            new DatabaseStartupLogger(pool).run(new DefaultApplicationArguments());

            assertThat(output.getOut())
                    .contains("Database JDBC URL [" + jdbcUrl + "?<parameters omitted>]")
                    .contains("Database driver [PostgreSQL JDBC Driver " + driverVersion + "]")
                    .contains("Database version [PostgreSQL " + databaseVersion + "]")
                    .contains("Autocommit mode [false]", "Isolation level [REPEATABLE_READ]")
                    .contains("Hikari pool name [startup-diagnostics-test]", "Minimum idle connections [1]", "Maximum pool size [3]")
                    .doesNotContain("private-connection-marker", "password=", "undefined/unknown");
            assertThat(pool.getHikariPoolMXBean().getActiveConnections()).isZero();
            try (Connection connection = pool.getConnection()) {
                assertThat(connection.getAutoCommit()).isFalse();
                assertThat(connection.getTransactionIsolation()).isEqualTo(Connection.TRANSACTION_REPEATABLE_READ);
            }
        }
    }

    @Test
    void metadataFailureReturnsConnectionWithoutFailingStartupOrLoggingSecrets(CapturedOutput output) throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenThrow(new SQLException("password=private-error-marker", "08006", 7));

        assertThatCode(() -> new DatabaseStartupLogger(dataSource).run(new DefaultApplicationArguments()))
                .doesNotThrowAnyException();

        verify(connection).close();
        assertThat(output.getOut()).contains("Could not read startup database diagnostics", "SQLState=08006", "errorCode=7")
                .doesNotContain("password=", "private-error-marker");
    }
}
