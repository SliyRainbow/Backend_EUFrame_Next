package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.system.repository.SysConfigRepository;
import com.eypasoft.euframe.system.service.SysConfigService;
import com.eypasoft.euframe.system.service.RuntimeSettingsProviderImpl;
import com.eypasoft.euframe.system.service.SystemConfigurationSecrets;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReadTransactionIntegrationTest {
    @Test
    void cachedRuntimePolicyDoesNotOpenADatabaseTransaction() {
        try (var context = new AnnotationConfigApplicationContext(CacheConfig.class)) {
            var repository = context.getBean(SysConfigRepository.class);
            var manager = context.getBean(CountingTransactionManager.class);
            when(repository.findById("user_policy")).thenAnswer(call -> {
                assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
                return Optional.empty();
            });
            var policy = context.getBean(RuntimeSettingsProviderImpl.class);
            assertThat(policy.allowRegistration()).isTrue();
            assertThat(manager.starts.get()).isEqualTo(1);
            assertThat(policy.allowRegistration()).isTrue();
            assertThat(manager.starts.get()).isEqualTo(1);
            verify(repository, times(1)).findById("user_policy");
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @Import(EuframeApplication.CachingConfig.class)
    static class CacheConfig {
        @Bean CacheManager cacheManager() { return new ConcurrentMapCacheManager("system-config"); }
        @Bean com.eypasoft.euframe.config.RevisionCacheResolver revisionCacheResolver(
                org.springframework.beans.factory.ObjectProvider<CacheManager> managers) {
            return new com.eypasoft.euframe.config.RevisionCacheResolver(managers,
                    new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource()));
        }
        @Bean SysConfigRepository configs() { return mock(SysConfigRepository.class); }
        @Bean SystemConfigurationSecrets secrets() { return mock(SystemConfigurationSecrets.class); }
        @Bean SysConfigService service(SysConfigRepository configs, SystemConfigurationSecrets secrets) {
            return new SysConfigService(configs, secrets);
        }
        @Bean RuntimeSettingsProviderImpl policy(SysConfigService configs, SystemConfigurationSecrets secrets) {
            return new RuntimeSettingsProviderImpl(configs, secrets);
        }
        @Bean CountingTransactionManager transactionManager() {
            return new CountingTransactionManager(PostgresIntegrationDatabase.dataSource());
        }
    }

    static class CountingTransactionManager extends DataSourceTransactionManager {
        final AtomicInteger starts = new AtomicInteger();
        CountingTransactionManager(DataSource source) { super(source); }
        @Override protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition definition) {
            starts.incrementAndGet();
            super.doBegin(transaction, definition);
        }
    }
}
