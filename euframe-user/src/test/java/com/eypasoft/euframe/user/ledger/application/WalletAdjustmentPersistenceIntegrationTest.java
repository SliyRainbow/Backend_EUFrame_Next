package com.eypasoft.euframe.user.ledger.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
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

import java.math.BigDecimal;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.eypasoft.euframe.user.ledger.adapter.out.persistence.JpaWalletStorageAdapter;
import com.eypasoft.euframe.user.ledger.adapter.out.persistence.UserWallet;
import com.eypasoft.euframe.user.ledger.adapter.out.persistence.UserWalletRepository;
import com.eypasoft.euframe.user.ledger.adapter.out.persistence.WalletEntryRepository;

class WalletAdjustmentPersistenceIntegrationTest {
    private static final long USER = 9820711L;
    private LocalContainerEntityManagerFactoryBean persistence;
    private JdbcTemplate jdbc;
    private UserWalletService service;

    @BeforeEach void setup() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        persistence = new LocalContainerEntityManagerFactoryBean();
        persistence.setDataSource(source);
        persistence.setPackagesToScan(UserWallet.class.getPackageName());
        persistence.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        persistence.setJpaPropertyMap(Map.of("hibernate.physical_naming_strategy", "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));
        persistence.afterPropertiesSet();
        var factory = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(persistence.getObject()));
        var storage = new JpaWalletStorageAdapter(factory.getRepository(UserWalletRepository.class), factory.getRepository(WalletEntryRepository.class));
        var proxy = new ProxyFactory(new UserWalletService(storage));
        // UserWalletService 实现了 WalletPayment 契约接口后，ProxyFactory 默认走 JDK 接口代理，
        // 强转回具体类会 ClassCastException；这里要代理的是类本身（事务注解在类方法上）。
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(new JpaTransactionManager(persistence.getObject()), new AnnotationTransactionAttributeSource()));
        service = (UserWalletService) proxy.getProxy();
        jdbc.update("INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at,version,token_version) "
                + "VALUES(?,'wallet-review','x','USER',1,now(),now(),0,0)", USER);
        service.initializeAccount(USER);
    }

    @AfterEach void cleanup() {
        jdbc.update("DELETE FROM ledger.wallet_entry WHERE user_id=?", USER);
        jdbc.update("DELETE FROM ledger.user_wallet WHERE user_id=?", USER);
        jdbc.update("DELETE FROM identity.user_account WHERE id=?", USER);
        persistence.destroy();
    }

    @Test void oneAssetUpdatesReplayOnlyTheSamePayloadAndKeepBothBooksConsistent() {
        service.adjustTo(USER, new BigDecimal("10.00"), null, "ADMIN_WALLET:balance", USER, "reason");
        service.adjustTo(USER, new BigDecimal("10.0"), null, "ADMIN_WALLET:balance", USER, "reason");
        service.adjustTo(USER, null, 7L, "ADMIN_WALLET:points", USER, "reason");
        assertThat(service.getWallet(USER).balance()).isEqualByComparingTo("10");
        assertThat(service.getWallet(USER).points()).isEqualTo(7);
        assertConflict(() -> service.adjustTo(USER, new BigDecimal("11"), null, "ADMIN_WALLET:balance", USER, "reason"));
        assertConflict(() -> service.adjustTo(USER, new BigDecimal("10"), 7L, "ADMIN_WALLET:balance", USER, "reason"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger.wallet_entry WHERE user_id=? AND business_type='ADMIN_ADJUST'",
                Integer.class, USER)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT sum(amount) FROM ledger.wallet_entry WHERE user_id=? AND asset_type='BALANCE'",
                BigDecimal.class, USER)).isEqualByComparingTo("10");
    }

    @Test void invalidSecondAssetLeavesNoFirstAssetMutationOrJournalRow() {
        assertThatThrownBy(() -> service.adjustTo(USER, BigDecimal.TEN, -1L, "ADMIN_WALLET:invalid", USER, "reason"))
                .isInstanceOf(BusinessException.class);
        assertThat(service.getWallet(USER).balance()).isEqualByComparingTo("0");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger.wallet_entry WHERE user_id=? AND business_key='ADMIN_WALLET:invalid'",
                Integer.class, USER)).isZero();
    }

    @Test void concurrentSameKeyAppliesOneAdjustment() throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Void> adjustment = () -> {
                start.await();
                service.adjustTo(USER, BigDecimal.TEN, null, "ADMIN_WALLET:race", USER, "reason");
                return null;
            };
            var first = pool.submit(adjustment);
            var second = pool.submit(adjustment);
            start.countDown();
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }
        assertThat(service.getWallet(USER).balance()).isEqualByComparingTo("10");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger.wallet_entry WHERE user_id=? AND business_key='ADMIN_WALLET:race'",
                Integer.class, USER)).isEqualTo(1);
    }

    private static void assertConflict(Runnable operation) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(BusinessException.class, failure -> assertThat(failure.getStatus()).isEqualTo(409));
    }
}
