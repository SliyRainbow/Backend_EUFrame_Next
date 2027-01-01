package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.testsupport.PostgresTestImage;

import com.eypasoft.euframe.system.entity.SysConfig;
import com.eypasoft.euframe.system.repository.SysConfigRepository;
import tools.jackson.databind.json.JsonMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Actual pg_dump/pg_restore plus ciphertext recovery with a restored key, in disposable databases. */
class ConfigurationRecoveryIntegrationTest {
    private static final String KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

    @Test
    void migratesPlaintextThenRestoresCiphertextAndRequiresTheOriginalKey() throws Exception {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("INSERT INTO system.configuration(config_key,config_value) VALUES('oauth_config',?)",
                    "{\"qqAppKey\":\"recovery-private-value\",\"qqAppId\":\"app\"}");
            try (var persistence = persistence(source)) {
                var manager = new JpaTransactionManager(persistence.getObject());
                var repository = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(persistence.getObject()))
                        .getRepository(SysConfigRepository.class);
                var cipher = new ConfigurationSecretCipher(KEY, new MockEnvironment(), JsonMapper.builder().build());
                var secrets = new SystemConfigurationSecrets(repository, cipher, manager);
                secrets.afterPropertiesSet();
                assertThat(jdbc.queryForObject("SELECT config_value FROM system.configuration WHERE config_key='oauth_config'", String.class))
                        .doesNotContain("recovery-private-value");
                String recoveredSecret = new TransactionTemplate(manager).execute(status -> secrets.read("oauth_config", "qqAppKey"));
                assertThat(recoveredSecret).isEqualTo("recovery-private-value");
            }
            long started = System.nanoTime();
            assertThat(postgres.execInContainer("pg_dump", "-U", postgres.getUsername(), "-d", postgres.getDatabaseName(),
                    "-Fc", "-f", "/tmp/recovery.dump").getExitCode()).isZero();
            assertThat(postgres.execInContainer("createdb", "-U", postgres.getUsername(), "recovered").getExitCode()).isZero();
            assertThat(postgres.execInContainer("pg_restore", "--exit-on-error", "-U", postgres.getUsername(),
                    "-d", "recovered", "/tmp/recovery.dump").getExitCode()).isZero();
            String restoredUrl = "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/recovered";
            var recovered = new DriverManagerDataSource(restoredUrl, postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(recovered).locations("classpath:db/migration").load().validate();
            String ciphertext = new JdbcTemplate(recovered).queryForObject(
                    "SELECT encrypted_secrets FROM system.configuration WHERE config_key='oauth_config'", String.class);
            var restoredCipher = new ConfigurationSecretCipher(KEY, new MockEnvironment(), JsonMapper.builder().build());
            assertThat(restoredCipher.decrypt("configuration:oauth_config", ciphertext)).containsEntry("qqAppKey", "recovery-private-value");
            var wrongKey = new ConfigurationSecretCipher(
                    java.util.Base64.getEncoder().encodeToString(new byte[32]),
                    new MockEnvironment(), JsonMapper.builder().build());
            assertThatThrownBy(() -> wrongKey.decrypt("configuration:oauth_config", ciphertext)).isInstanceOf(IllegalStateException.class);
            java.nio.file.Files.createDirectories(java.nio.file.Path.of("target"));
            JsonMapper.builder().build().writerWithDefaultPrettyPrinter().writeValue(java.nio.file.Path.of("target", "recovery-drill.json").toFile(),
                    Map.of("ranAt", Instant.now().toString(), "restoreMs", (System.nanoTime() - started) / 1_000_000,
                            "scope", "Disposable synthetic database, not production RTO/RPO", "keyRecovery", "verified", "flywayValidation", "passed"));
        }
    }

    private Persistence persistence(javax.sql.DataSource source) {
        var factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(SysConfig.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of("hibernate.physical_naming_strategy", "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));
        factory.afterPropertiesSet();
        return new Persistence(factory);
    }

    private record Persistence(LocalContainerEntityManagerFactoryBean factory) implements AutoCloseable {
        jakarta.persistence.EntityManagerFactory getObject() { return factory.getObject(); }
        @Override public void close() { factory.destroy(); }
    }
}
