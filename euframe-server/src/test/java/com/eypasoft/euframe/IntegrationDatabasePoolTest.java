package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.assertj.core.api.Assertions.assertThat;

class IntegrationDatabasePoolTest {
    @Test
    void shortJdbcOperationsReuseSessionsAndDoNotRetainTransactionSettings() throws Exception {
        var source = PostgresIntegrationDatabase.dataSource();
        var sessions = new HashSet<Integer>();
        for (int attempt = 0; attempt < 128; attempt++) {
            try (var connection = source.getConnection(); var statement = connection.createStatement();
                 var result = statement.executeQuery("SELECT pg_backend_pid()")) {
                result.next();
                sessions.add(result.getInt(1));
                connection.setAutoCommit(false);
                connection.setReadOnly(true);
            }
        }
        assertThat(sessions.size()).isLessThan(128);
        try (var connection = source.getConnection()) {
            assertThat(connection.getAutoCommit()).isTrue();
            assertThat(connection.isReadOnly()).isFalse();
        }
    }
}
