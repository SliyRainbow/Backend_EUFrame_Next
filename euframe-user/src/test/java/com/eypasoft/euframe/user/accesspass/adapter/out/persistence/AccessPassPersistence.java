package com.eypasoft.euframe.user.accesspass.adapter.out.persistence;

import com.eypasoft.euframe.user.accesspass.application.port.out.AccessPassPersistencePort;
import com.eypasoft.euframe.user.accesspass.application.port.out.AccountBirthdayPort;
import com.eypasoft.euframe.user.accesspass.application.port.out.PassPlanPersistencePort;
import com.eypasoft.euframe.user.accesspass.application.port.out.PassPurchasePersistencePort;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import javax.sql.DataSource;

/**
 * 内容通行证持久化的测试装配：真实 PostgreSQL 上的四个出站端口与事务管理器。
 * 适配器是包私有的，只能在这个包里装配；持久化测试与应用层的集成测试共用它。
 */
public final class AccessPassPersistence implements AutoCloseable {

    private final EntityManagerFactory entityManagerFactory;
    private final PlatformTransactionManager transactions;
    private final JdbcTemplate jdbc;
    private final AccessPassPersistencePort passes;
    private final PassPlanPersistencePort plans;
    private final PassPurchasePersistencePort purchases;
    private final AccountBirthdayPort birthdays;

    private AccessPassPersistence(EntityManagerFactory entityManagerFactory, PlatformTransactionManager transactions,
                                  JdbcTemplate jdbc, AccessPassPersistencePort passes, PassPlanPersistencePort plans,
                                  PassPurchasePersistencePort purchases, AccountBirthdayPort birthdays) {
        this.entityManagerFactory = entityManagerFactory;
        this.transactions = transactions;
        this.jdbc = jdbc;
        this.passes = passes;
        this.plans = plans;
        this.purchases = purchases;
        this.birthdays = birthdays;
    }

    public static AccessPassPersistence open(DataSource source, Clock clock) {
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(AccessPassEntity.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.afterPropertiesSet();
        EntityManagerFactory entityManagerFactory = factory.getObject();

        // 由 EntityManagerFactory 认出数据源：同一事务里 JDBC（咨询锁）与 JPA 用同一个连接
        PlatformTransactionManager transactions = new JpaTransactionManager(entityManagerFactory);
        EntityManager shared = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        JpaRepositoryFactory repositories = new JpaRepositoryFactory(shared);
        AccessPassRepository passes = transactional(repositories.getRepository(AccessPassRepository.class), transactions);
        PassPlanRepository plans = transactional(repositories.getRepository(PassPlanRepository.class), transactions);
        PassPurchaseRepository purchases =
                transactional(repositories.getRepository(PassPurchaseRepository.class), transactions);
        NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(source);

        return new AccessPassPersistence(entityManagerFactory, transactions, new JdbcTemplate(source),
                new JpaAccessPassStorageAdapter(passes, named), new JpaPassPlanStorageAdapter(plans, clock),
                new JpaPassPurchaseStorageAdapter(purchases), new JdbcAccountBirthdayAdapter(named));
    }

    /** 给一个应用服务套上 {@code @Transactional} 语义：测试里没有 Spring 容器替它织入。按类代理。 */
    @SuppressWarnings("unchecked")
    public <T> T transactional(T service) {
        ProxyFactory proxy = new ProxyFactory(service);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return (T) proxy.getProxy();
    }

    /** 仓储按接口代理：Spring Data 的实现类上标着 {@code @Transactional}，拦截器据此开事务。 */
    @SuppressWarnings("unchecked")
    private static <T> T transactional(T repository, PlatformTransactionManager transactions) {
        ProxyFactory proxy = new ProxyFactory(repository);
        proxy.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return (T) proxy.getProxy();
    }

    public PlatformTransactionManager transactions() {
        return transactions;
    }

    public JdbcTemplate jdbc() {
        return jdbc;
    }

    public AccessPassPersistencePort passes() {
        return passes;
    }

    public PassPlanPersistencePort plans() {
        return plans;
    }

    public PassPurchasePersistencePort purchases() {
        return purchases;
    }

    public AccountBirthdayPort birthdays() {
        return birthdays;
    }

    /** 建一个测试账号；生日可空。 */
    public void createAccount(long userId, LocalDate birthday) {
        jdbc.update("INSERT INTO identity.user_account (id, password, role, status, created_at, updated_at, username,"
                + " version, token_version, birthday) VALUES (?, 'x', 'USER', 1, now(), now(), ?, 0, 1, ?)",
                userId, "pass_probe_" + userId, birthday == null ? null : java.sql.Date.valueOf(birthday));
    }

    /**
     * 清掉测试账号与它们名下的通行证数据，再清掉测试建的套餐。购买记录挡着删账号与套餐，先删它；
     * 通行证随账号级联删掉。
     */
    public void drop(Collection<Long> userIds, Collection<Long> planIds) {
        for (long userId : userIds) {
            jdbc.update("DELETE FROM identity.content_access_pass_purchase WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM identity.user_account WHERE id = ?", userId);
        }
        for (long planId : planIds) {
            jdbc.update("DELETE FROM identity.content_access_pass_plan WHERE id = ?", planId);
        }
    }

    @Override
    public void close() {
        entityManagerFactory.close();
    }
}
