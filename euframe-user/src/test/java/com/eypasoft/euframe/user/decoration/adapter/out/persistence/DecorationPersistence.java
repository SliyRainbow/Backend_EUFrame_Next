package com.eypasoft.euframe.user.decoration.adapter.out.persistence;

import com.eypasoft.euframe.user.decoration.application.port.out.DecorationCatalogPersistencePort;
import com.eypasoft.euframe.user.decoration.application.port.out.PurchasePersistencePort;
import com.eypasoft.euframe.user.decoration.application.port.out.WardrobePersistencePort;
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
import java.util.Collection;
import javax.sql.DataSource;

/**
 * 装扮持久化的测试装配：真实 PostgreSQL 上的三个存储端口与事务管理器。
 * 适配器是包私有的，只能在这个包里装配；持久化测试与应用层的集成测试共用它。
 */
public final class DecorationPersistence implements AutoCloseable {

    private final EntityManagerFactory entityManagerFactory;
    private final PlatformTransactionManager transactions;
    private final JdbcTemplate jdbc;
    private final DecorationCatalogPersistencePort catalog;
    private final WardrobePersistencePort wardrobe;
    private final PurchasePersistencePort purchases;

    private DecorationPersistence(EntityManagerFactory entityManagerFactory, PlatformTransactionManager transactions,
                                  JdbcTemplate jdbc, DecorationCatalogPersistencePort catalog,
                                  WardrobePersistencePort wardrobe, PurchasePersistencePort purchases) {
        this.entityManagerFactory = entityManagerFactory;
        this.transactions = transactions;
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.wardrobe = wardrobe;
        this.purchases = purchases;
    }

    public static DecorationPersistence open(DataSource source, Clock clock) {
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(CatalogItemEntity.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.afterPropertiesSet();
        EntityManagerFactory entityManagerFactory = factory.getObject();

        // 由 EntityManagerFactory 认出数据源：同一事务里 JDBC（咨询锁、穿戴查询）与 JPA 用同一个连接
        PlatformTransactionManager transactions = new JpaTransactionManager(entityManagerFactory);
        EntityManager shared = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        JpaRepositoryFactory repositories = new JpaRepositoryFactory(shared);
        CatalogItemRepository items = transactional(repositories.getRepository(CatalogItemRepository.class), transactions);
        OwnedItemRepository owned = transactional(repositories.getRepository(OwnedItemRepository.class), transactions);
        EquippedItemRepository equipped =
                transactional(repositories.getRepository(EquippedItemRepository.class), transactions);
        PurchaseRepository purchases = transactional(repositories.getRepository(PurchaseRepository.class), transactions);

        return new DecorationPersistence(entityManagerFactory, transactions, new JdbcTemplate(source),
                new JpaDecorationCatalogStorageAdapter(items, owned, purchases, clock),
                new JpaWardrobeStorageAdapter(owned, equipped, items, new NamedParameterJdbcTemplate(source), clock),
                new JpaPurchaseStorageAdapter(purchases));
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

    public DecorationCatalogPersistencePort catalog() {
        return catalog;
    }

    public WardrobePersistencePort wardrobe() {
        return wardrobe;
    }

    public PurchasePersistencePort purchases() {
        return purchases;
    }

    /** 建一个测试账号；status 1 正常、0 封禁。 */
    public void createAccount(long userId, int status) {
        jdbc.update("INSERT INTO identity.user_account (id, password, role, status, created_at, updated_at, username,"
                + " version, token_version) VALUES (?, 'x', 'USER', ?, now(), now(), ?, 0, 1)",
                userId, status, "decoration_probe_" + userId);
    }

    /**
     * 清掉测试账号与它们名下的装扮数据，再清掉测试建的装扮。购买记录挡着删账号与装扮，先删它；
     * 拥有与穿戴随账号级联删掉。
     */
    public void drop(Collection<Long> userIds, Collection<Long> itemIds) {
        for (long userId : userIds) {
            jdbc.update("DELETE FROM decoration.purchase WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM identity.user_account WHERE id = ?", userId);
        }
        for (long itemId : itemIds) {
            jdbc.update("DELETE FROM decoration.catalog_item WHERE id = ?", itemId);
        }
    }

    @Override
    public void close() {
        entityManagerFactory.close();
    }
}
