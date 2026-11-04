package com.eypasoft.euframe.config;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.springframework.context.annotation.Configuration;

class RevisionCacheResolverIntegrationTest {
    @Test
    void anOldReadCompletingAfterRevocationCannotRepopulateTheCurrentNamespace() throws Exception {
        try (var context = new AnnotationConfigApplicationContext(RevisionCacheTestConfiguration.class)) {
            var jdbc = context.getBean(JdbcTemplate.class);
            seed(jdbc);
            var probe = context.getBean(CachedProbe.class);
            var blocked = new BlockedRead();
            probe.blockNextRead(blocked);
            try (var worker = Executors.newSingleThreadExecutor()) {
                var old = worker.submit(probe::read);
                assertThat(blocked.loaded.await(5, TimeUnit.SECONDS)).isTrue();
                jdbc.update("UPDATE system.configuration SET config_name='revoked' WHERE config_key='revision-probe'");
                assertThat(probe.read()).isEqualTo("revoked");
                blocked.release.countDown();
                assertThat(old.get(5, TimeUnit.SECONDS)).isEqualTo("visible");
                // Old result remains physically cached, but no new request can address it.
                assertThat(probe.read()).isEqualTo("revoked");
            } finally {
                blocked.release.countDown();
                jdbc.update("DELETE FROM system.configuration WHERE config_key='revision-probe'");
            }
        }
    }

    @Test
    void rollbackDoesNotPublishUncommittedValuesOrAdvanceTheRevision() throws Exception {
        try (var context = new AnnotationConfigApplicationContext(RevisionCacheTestConfiguration.class)) {
            var jdbc = context.getBean(JdbcTemplate.class);
            var probe = context.getBean(CachedProbe.class);
            seed(jdbc);
            try {
                assertThat(probe.read()).isEqualTo("visible");
                long revision = revision(jdbc);
                var tx = new TransactionTemplate(new DataSourceTransactionManager(PostgresIntegrationDatabase.dataSource()));
                tx.executeWithoutResult(status -> {
                    jdbc.update("UPDATE system.configuration SET config_name='uncommitted' WHERE config_key='revision-probe'");
                    try { assertThat(probe.read()).isEqualTo("uncommitted"); }
                    catch (InterruptedException failure) { throw new IllegalStateException(failure); }
                    status.setRollbackOnly();
                });
                assertThat(revision(jdbc)).isEqualTo(revision);
                assertThat(probe.read()).isEqualTo("visible");
                jdbc.update("UPDATE system.configuration SET config_name='next' WHERE config_key='revision-probe'");
                assertThat(probe.read()).isEqualTo("next");
            } finally { jdbc.update("DELETE FROM system.configuration WHERE config_key='revision-probe'"); }
        }
    }

    @Test
    void missingAuthorityRejectsEvenAnAlreadyCachedValue() throws Exception {
        try (var context = new AnnotationConfigApplicationContext(RevisionCacheTestConfiguration.class)) {
            var jdbc = context.getBean(JdbcTemplate.class);
            seed(jdbc);
            var probe = context.getBean(CachedProbe.class);
            try {
                assertThat(probe.read()).isEqualTo("visible");
                long revision = revision(jdbc);
                jdbc.update("DELETE FROM system.cache_revision WHERE cache_name='system-config'");
                try { assertThatThrownBy(probe::read).isInstanceOf(IllegalStateException.class); }
                finally { jdbc.update("INSERT INTO system.cache_revision(cache_name,revision) VALUES('system-config',?)", revision); }
            } finally { jdbc.update("DELETE FROM system.configuration WHERE config_key='revision-probe'"); }
        }
    }

    private static void seed(JdbcTemplate jdbc) {
        jdbc.update("INSERT INTO system.configuration(config_key,config_name,config_value) VALUES('revision-probe','visible','{}')");
    }
    private static long revision(JdbcTemplate jdbc) {
        return jdbc.queryForObject("SELECT revision FROM system.cache_revision WHERE cache_name='system-config'", Long.class);
    }

    static final class BlockedRead {
        final CountDownLatch loaded = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
    }
    static class CachedProbe {
        private final JdbcTemplate jdbc;
        final AtomicReference<BlockedRead> block = new AtomicReference<>();
        CachedProbe(JdbcTemplate jdbc) { this.jdbc = jdbc; }
        public void blockNextRead(BlockedRead pause) { block.set(pause); }
        @Cacheable(cacheNames = "system-config", key = "'probe'", cacheResolver = "revisionCacheResolver")
        public String read() throws InterruptedException {
            String value = jdbc.queryForObject("SELECT config_name FROM system.configuration WHERE config_key='revision-probe'", String.class);
            var pause = block.getAndSet(null);
            if (pause != null) {
                pause.loaded.countDown();
                if (!pause.release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test timed out");
            }
            return value;
        }
    }
    @Configuration(proxyBeanMethods = false)
    @EnableCaching
    static class RevisionCacheTestConfiguration {
        @Bean JdbcTemplate jdbc() { return new JdbcTemplate(PostgresIntegrationDatabase.dataSource()); }
        @Bean CacheManager cacheManager() { return new ConcurrentMapCacheManager("system-config"); }
        @Bean RevisionCacheResolver revisionCacheResolver(ObjectProvider<CacheManager> manager) {
            return new RevisionCacheResolver(manager, new NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource()));
        }
        @Bean CachedProbe probe(JdbcTemplate jdbc) { return new CachedProbe(jdbc); }
    }
}
