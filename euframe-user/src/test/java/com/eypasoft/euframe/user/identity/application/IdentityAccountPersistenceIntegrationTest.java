package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.growth.application.port.in.UserGrowthUseCase;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.JpaIdentityAccountAdapter;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.User;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.UserRepository;
import com.eypasoft.euframe.user.identity.application.command.RegisterAccountCommand;
import com.eypasoft.euframe.user.identity.application.port.in.AuthenticationUseCase;
import com.eypasoft.euframe.user.identity.application.port.in.RefreshSessionUseCase;
import com.eypasoft.euframe.user.identity.domain.IdentityAccount;
import com.eypasoft.euframe.user.ledger.adapter.out.persistence.JpaWalletStorageAdapter;
import com.eypasoft.euframe.user.ledger.adapter.out.persistence.UserWallet;
import com.eypasoft.euframe.user.ledger.adapter.out.persistence.UserWalletRepository;
import com.eypasoft.euframe.user.ledger.adapter.out.persistence.WalletEntryRepository;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Real mappings and transaction boundaries for account snapshots, credentials and provisioning. */
class IdentityAccountPersistenceIntegrationTest {
    private static final String USERNAME = "identity-migration-probe";
    private LocalContainerEntityManagerFactoryBean factory;
    private JpaRepositoryFactory repositories;
    private JpaIdentityAccountAdapter accounts;
    private TransactionTemplate tx;
    private JpaTransactionManager manager;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(User.class.getPackageName(), UserWallet.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of("hibernate.physical_naming_strategy",
                "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));
        factory.afterPropertiesSet();
        repositories = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(factory.getObject()));
        accounts = new JpaIdentityAccountAdapter(repositories.getRepository(UserRepository.class));
        manager = new JpaTransactionManager(factory.getObject());
        manager.setDataSource(source);
        tx = new TransactionTemplate(manager);
    }

    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM identity.user_account WHERE username=?", USERNAME);
        factory.destroy();
    }

    @Test
    void profileWritesPreserveCredentialStateAndReturnThePersistedVersion() {
        var saved = tx.execute(status -> accounts.save(account()));
        assertThat(saved.getId()).isPositive();
        assertThat(saved.getEmail()).isEqualTo("identity-probe@example.test");
        var updated = tx.execute(status -> {
            var locked = accounts.lockByLogin(" IDENTITY-PROBE@EXAMPLE.TEST ").orElseThrow();
            locked.setBio("profile revision");
            return accounts.save(locked);
        });
        var loaded = tx.execute(status -> accounts.findById(saved.getId()).orElseThrow());
        assertThat(loaded.getBio()).isEqualTo("profile revision");
        assertThat(loaded.getPassword()).isEqualTo("credential-hash");
        assertThat(loaded.getTokenVersion()).isEqualTo(7);
        assertThat(loaded.getRole()).isEqualTo("EDITOR");
        assertThat(loaded.getBirthday()).isEqualTo(LocalDate.of(2000, 1, 2));
        assertThat(updated.getVersion()).isGreaterThan(saved.getVersion());
        assertThat(loaded.getVersion()).isEqualTo(updated.getVersion());
    }

    @Test
    void aStaleSnapshotCannotOverwriteNewCredentials() {
        var stale = tx.execute(status -> accounts.save(account()));
        tx.executeWithoutResult(status -> {
            var current = accounts.lockById(stale.getId()).orElseThrow();
            current.setPassword("new-hash");
            current.bumpTokenVersion();
            accounts.save(current);
        });
        stale.setBio("stale update");
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> accounts.save(stale)))
                .isInstanceOf(jakarta.persistence.OptimisticLockException.class);
        var current = tx.execute(status -> accounts.findById(stale.getId()).orElseThrow());
        assertThat(current.getPassword()).isEqualTo("new-hash");
        assertThat(current.getTokenVersion()).isEqualTo(8);
        assertThat(current.getBio()).isNull();
    }

    @Test
    void provisioningFailureRollsBackTheAccountWalletAndOpeningEntry() {
        var settings = mock(RuntimeSettingsProvider.class);
        when(settings.allowRegistration()).thenReturn(true);
        var growth = mock(UserGrowthUseCase.class);
        doThrow(new IllegalStateException("growth unavailable")).when(growth).initializeAccount(anyLong());
        var wallets = new UserWalletService(new JpaWalletStorageAdapter(repositories.getRepository(UserWalletRepository.class),
                repositories.getRepository(WalletEntryRepository.class)));
        var password = mock(PasswordEncoder.class);
        when(password.encode("TestPass123")).thenReturn("encoded");
        var service = new AuthService(accounts, password, mock(JwtUtil.class), settings,
                growth, wallets, mock(RefreshSessionUseCase.class), mock(EmailVerificationService.class));
        var proxy = new ProxyFactory(service);
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        var auth = (AuthenticationUseCase) proxy.getProxy();
        long walletsBefore = jdbc.queryForObject("SELECT count(*) FROM ledger.user_wallet", Long.class);
        long entriesBefore = jdbc.queryForObject("SELECT count(*) FROM ledger.wallet_entry", Long.class);
        assertThatThrownBy(() -> auth.register(new RegisterAccountCommand(USERNAME, null,
                "identity-probe@example.test", "TestPass123", null))).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM identity.user_account WHERE username=?", Long.class, USERNAME)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger.user_wallet", Long.class)).isEqualTo(walletsBefore);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger.wallet_entry", Long.class)).isEqualTo(entriesBefore);
    }

    private static IdentityAccount account() {
        var account = new IdentityAccount();
        account.setUsername(USERNAME);
        account.setEmail("IDENTITY-PROBE@EXAMPLE.TEST");
        account.setPassword("credential-hash");
        account.setRole("EDITOR");
        account.setTokenVersion(7L);
        account.setBirthday(LocalDate.of(2000, 1, 2));
        return account;
    }
}
