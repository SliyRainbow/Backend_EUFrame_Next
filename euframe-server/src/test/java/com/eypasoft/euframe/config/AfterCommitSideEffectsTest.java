package com.eypasoft.euframe.config;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class AfterCommitSideEffectsTest {
    @Test
    void rollbackSkipsSideEffectsAndSideEffectCommitFailureCannotUndoMainCommit() {
        var source = PostgresIntegrationDatabase.dataSource();
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE public.side_effect_probe(id int, CONSTRAINT probe_unique UNIQUE(id) DEFERRABLE INITIALLY DEFERRED)");
        try {
            var transactions = new DataSourceTransactionManager(source);
            var main = new TransactionTemplate(transactions);
            var effects = new AfterCommitSideEffects(transactions);
            var count = new AtomicInteger();
            main.executeWithoutResult(status -> {
                effects.run("rolled-back", count::incrementAndGet);
                assertThat(count.get()).isZero();
                status.setRollbackOnly();
            });
            assertThat(count.get()).isZero();
            assertThatCode(() -> main.executeWithoutResult(status -> {
                jdbc.update("INSERT INTO public.side_effect_probe VALUES(1)");
                effects.run("commit-conflict", () -> jdbc.update("INSERT INTO public.side_effect_probe VALUES(2),(2)"));
            })).doesNotThrowAnyException();
            assertThat(jdbc.queryForList("SELECT id FROM public.side_effect_probe", Integer.class)).containsExactly(1);
        } finally { jdbc.execute("DROP TABLE public.side_effect_probe"); }
    }
}
