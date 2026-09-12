package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.system.repository.SysConfigRepository;
import com.eypasoft.euframe.system.service.SysConfigService;
import com.eypasoft.euframe.system.service.RuntimeSettingsProviderImpl;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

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
        @Bean SysConfigRepository configs() { return mock(SysConfigRepository.class); }
        @Bean SysConfigService service(SysConfigRepository configs) { return new SysConfigService(configs); }
        @Bean RuntimeSettingsProviderImpl policy(SysConfigService configs) { return new RuntimeSettingsProviderImpl(configs); }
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
