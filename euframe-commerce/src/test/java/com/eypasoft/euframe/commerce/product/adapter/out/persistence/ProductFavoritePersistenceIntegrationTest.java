package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import com.eypasoft.euframe.commerce.product.application.port.out.ProductFavoritePersistencePort;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 商品收藏在真实 PostgreSQL 上的持久化语义。
 *
 * <p>特意跑真库：本用例要证的几件事——复合主键挡住重复收藏、商品删除时级联清收藏、
 * 「只算在售」的 EXISTS 子句——都是数据库在兜底，在内存替身上绿灯没有意义。</p>
 */
class ProductFavoritePersistenceIntegrationTest {

    private static final long BUYER_ID = 9971L;
    private static final long OWNER_ID = 9972L;

    private EntityManagerFactory entityManagerFactory;
    private ProductFavoritePersistencePort favorites;
    private long merchantId;

    @BeforeEach
    void setUp() {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(ProductPersistenceUnit.PACKAGES);
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.afterPropertiesSet();
        entityManagerFactory = factory.getObject();

        PlatformTransactionManager transactions = new JpaTransactionManager(entityManagerFactory);
        var sharedEm = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        JpaRepositoryFactory repositories = new JpaRepositoryFactory(sharedEm);
        favorites = new JpaProductFavoriteStorageAdapter(
                transactional(repositories.getRepository(ProductFavoriteRepository.class), transactions));

        for (long id : new long[]{BUYER_ID, OWNER_ID}) {
            executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                    + " updated_at, username, version, token_version)"
                    + " VALUES (" + id + ", 'x', 'USER', 1, now(), now(), 'fav_probe_" + id + "', 0, 1)");
        }
        merchantId = insertMerchant();
    }

    @AfterEach
    void tearDown() {
        // 顺序即依赖方向：收藏引用商品与账号，商品引用商户，商户引用账号。
        executeSql("DELETE FROM commerce.product_favorite WHERE user_id = " + BUYER_ID);
        executeSql("DELETE FROM commerce.product WHERE merchant_id = " + merchantId);
        executeSql("DELETE FROM commerce.merchant WHERE owner_user_id = " + OWNER_ID);
        executeSql("DELETE FROM identity.user_account WHERE id IN (" + BUYER_ID + ", " + OWNER_ID + ")");
        entityManagerFactory.close();
    }

    @Test
    void addingTheSameProductTwiceKeepsOneRow() {
        // 复合主键 (user_id, product_id) 就是「一人一件只能收藏一次」这条规则本身
        long productId = insertProduct("亚克力立牌", "LISTED");

        assertThat(favorites.add(BUYER_ID, productId)).isTrue();
        assertThat(favorites.add(BUYER_ID, productId)).isFalse();
        assertThat(favorites.countByUser(BUYER_ID)).isEqualTo(1);
    }

    @Test
    void removingReportsWhetherArowWasActuallyDeleted() {
        long productId = insertProduct("亚克力立牌", "LISTED");
        favorites.add(BUYER_ID, productId);

        assertThat(favorites.remove(BUYER_ID, productId)).isTrue();
        assertThat(favorites.remove(BUYER_ID, productId)).isFalse();
        assertThat(favorites.countByUser(BUYER_ID)).isZero();
    }

    @Test
    void onlyListedProductsCountAndAppear() {
        // 收藏 3 件、其中 2 件不在售：列表与计数必须给出同一个答案
        long listed = insertProduct("在售的", "LISTED");
        long delisted = insertProduct("已下架的", "DELISTED");
        long draft = insertProduct("草稿", "DRAFT");
        favorites.add(BUYER_ID, listed);
        favorites.add(BUYER_ID, delisted);
        favorites.add(BUYER_ID, draft);

        assertThat(favorites.countByUser(BUYER_ID)).isEqualTo(1);
        assertThat(favorites.findProductIdsByUser(BUYER_ID, new PageWindow(0, 20)).content())
                .containsExactly(listed);
    }

    @Test
    void theListIsNewestFavouriteFirst() {
        long first = insertProduct("先收藏的", "LISTED");
        long second = insertProduct("后收藏的", "LISTED");
        favorites.add(BUYER_ID, first);
        favorites.add(BUYER_ID, second);

        assertThat(favorites.findProductIdsByUser(BUYER_ID, new PageWindow(0, 20)).content())
                .containsExactly(second, first);
    }

    @Test
    void batchLookupAnswersForAWholePageAtOnce() {
        long favourited = insertProduct("收藏了的", "LISTED");
        long notFavourited = insertProduct("没收藏的", "LISTED");
        favorites.add(BUYER_ID, favourited);

        Set<Long> matched = favorites.findFavoritedProductIds(
                BUYER_ID, List.of(favourited, notFavourited));

        assertThat(matched).containsExactly(favourited);
        assertThat(favorites.findFavoritedProductIds(BUYER_ID, List.of())).isEmpty();
    }

    @Test
    void deletingAProductCascadesToItsFavourites() {
        // 买家的心愿单里不该留着一个已不存在的商品
        long productId = insertProduct("要被删的", "LISTED");
        favorites.add(BUYER_ID, productId);
        assertThat(rawFavoriteRows()).isEqualTo(1);

        executeSql("DELETE FROM commerce.product WHERE id = " + productId);

        assertThat(rawFavoriteRows()).isZero();
    }

    /** 绕过「只算在售」的过滤，直接数表里的行——用于验证级联真的删掉了数据。 */
    private int rawFavoriteRows() {
        return queryInt("SELECT count(*) FROM commerce.product_favorite WHERE user_id = " + BUYER_ID);
    }

    private long insertMerchant() {
        return queryLong("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                + " VALUES (" + OWNER_ID + ", '收藏测试商户') RETURNING id");
    }

    /** ck_product_listed_at：上过架的商品必须有 listed_at，草稿必须没有。 */
    private long insertProduct(String title, String status) {
        String listedAt = "DRAFT".equals(status) || "IN_REVIEW".equals(status) ? "NULL" : "now()";
        return queryLong("INSERT INTO commerce.product (merchant_id, title, status, listed_at)"
                + " VALUES (" + merchantId + ", '" + title + "', '" + status + "', "
                + listedAt + ") RETURNING id");
    }

    private long queryLong(String sql) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
            try (ResultSet rs = statement.getResultSet()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private int queryInt(String sql) {
        return (int) queryLong(sql);
    }

    @SuppressWarnings("unchecked")
    private static <T> T transactional(T repository, PlatformTransactionManager transactions) {
        ProxyFactory proxy = new ProxyFactory(repository);
        proxy.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return (T) proxy.getProxy();
    }

    private void executeSql(String sql) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }
}
