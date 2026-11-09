package com.eypasoft.euframe.config;

import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;

/** Reports the existing Spring-managed datasource, whose details Hibernate 6.6 leaves unknown. */
@Component
public class DatabaseStartupLogger implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DatabaseStartupLogger.class);

    private final DataSource dataSource;

    public DatabaseStartupLogger(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!log.isInfoEnabled()) return;

        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metadata = connection.getMetaData();
            String poolInfo = "";
            if (dataSource.isWrapperFor(HikariDataSource.class)) {
                HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
                poolInfo = "\n    Hikari pool name [%s]\n    Minimum idle connections [%d]\n    Maximum pool size [%d]"
                        .formatted(pool.getPoolName(), pool.getMinimumIdle(), pool.getMaximumPoolSize());
            }
            log.info("""
                    Database info:
                        Database JDBC URL [{}]
                        Database driver [{} {}]
                        Database version [{} {}]
                        Autocommit mode [{}]
                        Isolation level [{}]{}""",
                    withoutQueryParameters(metadata.getURL()), metadata.getDriverName(), metadata.getDriverVersion(),
                    metadata.getDatabaseProductName(), metadata.getDatabaseProductVersion(), connection.getAutoCommit(),
                    isolationName(connection.getTransactionIsolation()), poolInfo);
        } catch (SQLException exception) {
            // Diagnostics must not fail startup or expose connection credentials from exception messages.
            log.warn("Could not read startup database diagnostics (SQLState={}, errorCode={})",
                    exception.getSQLState(), exception.getErrorCode());
        }
    }

    private static String withoutQueryParameters(String jdbcUrl) {
        // PostgreSQL JDBC URLs can carry passwords and other secrets in query parameters.
        int queryStart = jdbcUrl.indexOf('?');
        return queryStart < 0 ? jdbcUrl : jdbcUrl.substring(0, queryStart) + "?<parameters omitted>";
    }

    private static String isolationName(int isolation) {
        return switch (isolation) {
            case Connection.TRANSACTION_NONE -> "NONE";
            case Connection.TRANSACTION_READ_UNCOMMITTED -> "READ_UNCOMMITTED";
            case Connection.TRANSACTION_READ_COMMITTED -> "READ_COMMITTED";
            case Connection.TRANSACTION_REPEATABLE_READ -> "REPEATABLE_READ";
            case Connection.TRANSACTION_SERIALIZABLE -> "SERIALIZABLE";
            default -> Integer.toString(isolation);
        };
    }
}
