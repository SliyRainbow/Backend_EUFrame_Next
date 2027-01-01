package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.objectstorage.StorageAdapterRegistry;
import com.eypasoft.euframe.objectstorage.StorageLocationCatalog;
import com.eypasoft.euframe.objectstorage.local.LocalStorageProviderFactory;
import com.eypasoft.euframe.system.entity.StorageLocationEntity;
import com.eypasoft.euframe.system.repository.StorageLocationRepository;
import com.eypasoft.euframe.system.application.port.in.ManageStorageLocationsUseCase;
import com.eypasoft.euframe.system.application.port.in.ManageStorageLocationsUseCase.SaveLocation;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Upload selection and configuration changes share a real database lock, without holding it during object I/O. */
class StorageBindingConcurrencyIntegrationTest {
    private static final String CODE = "binding-concurrency-probe";
    private LocalContainerEntityManagerFactoryBean factory;
    private TransactionTemplate tx;
    private ManageStorageLocationsUseCase admin;
    private StorageLocationCatalog catalog;
    private JdbcTemplate jdbc;
    private List<String> previousDefaults;

    @BeforeEach
    void setUp() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        previousDefaults = jdbc.queryForList("SELECT location_code FROM system.storage_location WHERE default_upload", String.class);
        factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(StorageLocationEntity.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of("hibernate.physical_naming_strategy",
                "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));
        factory.afterPropertiesSet();
        var repository = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(factory.getObject()))
                .getRepository(StorageLocationRepository.class);
        var manager = new JpaTransactionManager(factory.getObject());
        manager.setDataSource(source);
        tx = new TransactionTemplate(manager);
        var cipher = new ConfigurationSecretCipher("MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
                new MockEnvironment(), JsonMapper.builder().build());
        var catalogProxy = new ProxyFactory(new StorageLocationCatalogService(repository, cipher));
        catalogProxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        catalog = (StorageLocationCatalog) catalogProxy.getProxy();
        var adminProxy = new ProxyFactory(new StorageLocationAdminService(repository, cipher,
                new StorageAdapterRegistry(List.of(new LocalStorageProviderFactory())), catalog, List.of(), mock(RuntimeSettingsProvider.class)));
        adminProxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        admin = (ManageStorageLocationsUseCase) adminProxy.getProxy();
        admin.save(location("original-root"));
    }

    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM system.storage_location WHERE location_code=?", CODE);
        previousDefaults.forEach(code -> jdbc.update("UPDATE system.storage_location SET default_upload=true WHERE location_code=?", code));
        factory.destroy();
    }

    @Test
    void selectionCommitsBindingProtectionBeforeAnUploadSessionExists() {
        admin.save(location("revised-root"));
        assertThat(catalog.defaultUploadLocation().orElseThrow().settings()).containsEntry("root", "revised-root");
        assertThat(jdbc.queryForObject("SELECT binding_locked_at IS NOT NULL FROM system.storage_location WHERE location_code=?",
                Boolean.class, CODE)).isTrue();
        assertThatThrownBy(() -> admin.save(location("different-root"))).isInstanceOf(BusinessException.class);
        assertThat(admin.listViews()).filteredOn(view -> view.locationCode().equals(CODE)).singleElement()
                .satisfies(view -> assertThat(view.referenced()).isTrue());
        admin.save(location("revised-root"));
    }

    @Test
    void aConcurrentSaveWaitsForSelectionThenRejectsMovingTheBinding() throws Exception {
        var selected = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var saving = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var selection = executor.submit(() -> tx.execute(status -> {
                var location = catalog.defaultUploadLocation().orElseThrow();
                selected.countDown();
                await(release);
                return location;
            }));
            assertThat(selected.await(5, TimeUnit.SECONDS)).isTrue();
            var change = executor.submit(() -> {
                saving.countDown();
                return admin.save(location("moved-root"));
            });
            try {
                assertThat(saving.await(5, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> change.get(150, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            } finally {
                release.countDown();
            }
            assertThat(selection.get(5, TimeUnit.SECONDS).settings()).containsEntry("root", "original-root");
            assertThatThrownBy(() -> change.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(BusinessException.class);
        }
    }

    @Test
    void selectionWaitsForAnEarlierSaveAndUsesTheCommittedBinding() throws Exception {
        var saved = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var change = executor.submit(() -> tx.execute(status -> {
                admin.save(location("committed-root"));
                saved.countDown();
                await(release);
                return true;
            }));
            assertThat(saved.await(5, TimeUnit.SECONDS)).isTrue();
            var selection = executor.submit(() -> catalog.defaultUploadLocation().orElseThrow());
            try {
                assertThatThrownBy(() -> selection.get(150, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            } finally {
                release.countDown();
            }
            assertThat(change.get(5, TimeUnit.SECONDS)).isTrue();
            assertThat(selection.get(5, TimeUnit.SECONDS).settings()).containsEntry("root", "committed-root");
        }
    }

    private static SaveLocation location(String root) {
        return new SaveLocation(CODE, "Binding concurrency", "local", true, true, "application-stream", "",
                Map.of("root", root), Map.of());
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Timed out waiting for the concurrent operation");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }
}
