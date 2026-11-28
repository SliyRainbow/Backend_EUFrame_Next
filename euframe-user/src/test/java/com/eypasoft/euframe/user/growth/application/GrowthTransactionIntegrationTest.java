package com.eypasoft.euframe.user.growth.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.dto.GrowthRuleDTO;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.ExperienceEntryRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.JpaGrowthAccountAdapter;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.JpaGrowthRewardAdapter;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.JpaGrowthRuleAdapter;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.LevelRuleRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.RewardFactRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.SignInConfigRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.TaskRuleRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserGrowthAccount;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserGrowthAccountRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserSignInRecordRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserSignInRepository;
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
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GrowthTransactionIntegrationTest {
    private static final long USER = 9_879_501L;
    private JdbcTemplate jdbc;
    private LocalContainerEntityManagerFactoryBean factory;
    private JpaTransactionManager manager;
    private JpaGrowthAccountAdapter accounts;
    private JpaGrowthRuleAdapter rules;
    private JpaGrowthRewardAdapter rewards;
    private JpaWalletStorageAdapter walletStorage;
    private UserWalletService wallets;
    private UserGrowthService service;
    private BusinessTimeProvider time;

    @BeforeEach
    void setUp() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        cleanup();
        jdbc.update("""
                INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at,version,token_version)
                VALUES (?,'growth-tx-probe','x','USER',1,now(),now(),0,0)
                """, USER);
        factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(UserGrowthAccount.class.getPackageName(), UserWallet.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of("hibernate.physical_naming_strategy",
                "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));
        factory.afterPropertiesSet();
        var repositories = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(factory.getObject()));
        accounts = new JpaGrowthAccountAdapter(repositories.getRepository(UserGrowthAccountRepository.class),
                repositories.getRepository(UserSignInRepository.class), repositories.getRepository(UserSignInRecordRepository.class));
        rules = new JpaGrowthRuleAdapter(repositories.getRepository(LevelRuleRepository.class),
                repositories.getRepository(TaskRuleRepository.class), repositories.getRepository(SignInConfigRepository.class));
        rewards = new JpaGrowthRewardAdapter(repositories.getRepository(RewardFactRepository.class),
                repositories.getRepository(ExperienceEntryRepository.class));
        walletStorage = new JpaWalletStorageAdapter(repositories.getRepository(UserWalletRepository.class),
                repositories.getRepository(WalletEntryRepository.class));
        manager = new JpaTransactionManager(factory.getObject());
        manager.setDataSource(source);
        wallets = (UserWalletService) transactional(new UserWalletService(walletStorage));
        time = new BusinessTimeProvider(Clock.fixed(Instant.parse("2026-07-28T12:00:00Z"), ZoneId.of("UTC")), ZoneId.of("Asia/Shanghai"));
        service = growth(wallets);
        wallets.initializeAccount(USER);
        service.initializeAccount(USER);
    }

    @AfterEach
    void tearDown() {
        cleanup();
        if (factory != null) factory.destroy();
    }

    @Test
    void administrativeRetryMatchesTheStoredPayloadAndDoesNotCreditTwice() {
        service.adminAdjust(USER, 3, 5, "same", "retry", null);
        service.adminAdjust(USER, 3, 5, "same", "retry", null);
        var conflict = assertThrows(BusinessException.class, () -> service.adminAdjust(USER, 4, 5, "same", "retry", null));
        assertThat(conflict.getStatus()).isEqualTo(409);
        assertThat(service.getAccountSnapshot(USER).experience()).isEqualTo(5);
        assertThat(wallets.getWallet(USER).points()).isEqualTo(3);
        assertThat(rewardCount("ADMIN_ADJUST")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger.wallet_entry WHERE user_id=? AND business_type='ADMIN_ADJUST'",
                Long.class, USER)).isEqualTo(1);
    }

    @Test
    void failureAfterWalletWriteRollsBackGrowthRewardsAndWalletTogether() {
        var failingWallet = new UserWalletService(walletStorage) {
            @Override
            public void creditPoints(Long userId, long amount, String type, String key, Long operator, String description) {
                super.creditPoints(userId, amount, type, key, operator, description);
                throw new IllegalStateException("Failure after wallet mutation");
            }
        };
        var failing = growth(failingWallet);
        assertThrows(IllegalStateException.class, () -> failing.adminAdjust(USER, 3, 5, "rollback", "rollback", null));
        assertThat(service.getAccountSnapshot(USER).experience()).isZero();
        assertThat(wallets.getWallet(USER).points()).isZero();
        assertThat(rewardCount("ADMIN_ADJUST")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM growth.experience_entry "
                + "WHERE user_id=? AND business_type='ADMIN_ADJUST'", Long.class, USER)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger.wallet_entry "
                + "WHERE user_id=? AND business_type='ADMIN_ADJUST'", Long.class, USER)).isZero();
    }

    @Test
    void concurrentIdenticalAdjustmentsCommitOneRewardFact() throws Exception {
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                start.await();
                service.adminAdjust(USER, 3, 5, "concurrent", "concurrent", null);
                return true;
            });
            var second = executor.submit(() -> {
                start.await();
                service.adminAdjust(USER, 3, 5, "concurrent", "concurrent", null);
                return true;
            });
            start.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS)).isTrue();
            assertThat(second.get(5, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(rewardCount("ADMIN_ADJUST")).isEqualTo(1);
        assertThat(service.getAccountSnapshot(USER).experience()).isEqualTo(5);
        assertThat(wallets.getWallet(USER).points()).isEqualTo(3);
    }

    @Test
    void concurrentSignInCommitsOneDailyFactAndOneReward() throws Exception {
        var start = new CountDownLatch(1);
        int completed;
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                start.await();
                return signInResult();
            });
            var second = executor.submit(() -> {
                start.await();
                return signInResult();
            });
            start.countDown();
            completed = first.get(5, TimeUnit.SECONDS) + second.get(5, TimeUnit.SECONDS);
        }
        assertThat(completed).isEqualTo(1);
        assertThat(rewardCount("SIGN_IN")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM growth.sign_in_record WHERE user_id=?", Long.class, USER)).isEqualTo(1);
        var points = jdbc.queryForObject("SELECT reward_points FROM growth.sign_in_record WHERE user_id=?", Integer.class, USER);
        var exp = jdbc.queryForObject("SELECT reward_exp FROM growth.sign_in_record WHERE user_id=?", Integer.class, USER);
        assertThat(wallets.getWallet(USER).points()).isEqualTo(points.longValue());
        assertThat(service.getAccountSnapshot(USER).experience()).isEqualTo(exp.longValue());
    }

    @Test
    void signInConfigurationCanBeSavedWithoutReplacingExistingIdentifiers() {
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            var admin = new GrowthAdministrationService(rules, service);
            var existing = admin.getSignInConfigs();
            assertThat(existing).isNotEmpty();
            var changed = existing.stream().map(rule -> new GrowthRuleDTO.SignIn(rule.id(), rule.dayNumber(),
                    rule.rewardPoints() + 1, rule.rewardExp(), rule.extraReward(), rule.isCycleEnd())).toList();
            admin.updateSignInConfigs(changed);
            assertThat(admin.getSignInConfigs()).isEqualTo(changed);
            status.setRollbackOnly();
        });
    }

    @Test
    void replacingRewardSlotsPreservesTheirIdentityAndHistoricalSignInRewards() {
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            var signed = service.performSignIn(USER);
            var admin = new GrowthAdministrationService(rules, service);
            var existing = admin.getSignInConfigs();
            var first = existing.getFirst();
            admin.updateSignInConfigs(java.util.List.of(new GrowthRuleDTO.SignIn(null, first.dayNumber(),
                    first.rewardPoints() + 10, first.rewardExp() + 10, null, false)));
            assertThat(admin.getSignInConfigs()).hasSize(1);
            assertThat(admin.getSignInConfigs().getFirst().id()).isEqualTo(first.id());
            assertThat(jdbc.queryForObject("SELECT reward_points FROM growth.sign_in_record WHERE user_id=?",
                    Integer.class, USER)).isEqualTo(signed.getRewardPoints());
            assertThat(service.getAccountSnapshot(USER).experience()).isEqualTo(signed.getRewardExp());
            status.setRollbackOnly();
        });
    }

    private int signInResult() {
        try {
            service.performSignIn(USER);
            return 1;
        } catch (BusinessException alreadySigned) {
            assertThat(alreadySigned.getStatus()).isEqualTo(400);
            return 0;
        }
    }

    private UserGrowthService growth(UserWalletService wallet) {
        return (UserGrowthService) transactional(new UserGrowthService(accounts, wallet, rules, rewards, time));
    }
    private Object transactional(Object target) {
        var proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return proxy.getProxy();
    }
    private long rewardCount(String type) {
        return jdbc.queryForObject("SELECT count(*) FROM growth.reward_fact WHERE user_id=? AND business_type=?", Long.class, USER, type);
    }
    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM growth.sign_in_record WHERE user_id=?", USER);
        jdbc.update("DELETE FROM growth.sign_in_state WHERE user_id=?", USER);
        jdbc.update("DELETE FROM growth.experience_entry WHERE user_id=?", USER);
        jdbc.update("DELETE FROM growth.reward_fact WHERE user_id=?", USER);
        jdbc.update("DELETE FROM growth.user_growth_account WHERE user_id=?", USER);
        jdbc.update("DELETE FROM ledger.wallet_entry WHERE user_id=?", USER);
        jdbc.update("DELETE FROM ledger.user_wallet WHERE user_id=?", USER);
        jdbc.update("DELETE FROM identity.user_account WHERE id=?", USER);
    }
}
