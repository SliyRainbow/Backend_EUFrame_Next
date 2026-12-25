package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import com.eypasoft.euframe.commerce.product.application.port.out.ProductCategoryPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.ProductCategory;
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
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 商品分类在真实 PostgreSQL 上的持久化语义。
 *
 * <p>特意跑真库而不是内存库：本用例要证的几件事——slug 唯一、非自父 CHECK、
 * 父 FK 的 RESTRICT、商品侧 FK 的 SET NULL——都是数据库约束在兜底，
 * 在 H2 上行为不同，绿灯会是假的。</p>
 *
 * <p>测试分类使用 {@code it-} 前缀隔离并在结束后清理，不依赖预置业务分类。</p>
 */
class ProductCategoryPersistenceIntegrationTest {

    private static final long OWNER_ID = 9941L;
    /** 刻意取遥远的过去：created_at 走数据库默认（真实当前时间），与适配器写的 updated_at 一眼可分。 */
    private static final Instant FIRST_SAVE = Instant.parse("2001-01-01T00:00:00Z");
    private static final Instant SECOND_SAVE = Instant.parse("2001-01-02T00:00:00Z");

    private EntityManagerFactory entityManagerFactory;
    private ProductCategoryRepository repository;
    private PlatformTransactionManager transactions;
    private ProductCategoryPersistencePort storage;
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

        transactions = new JpaTransactionManager(entityManagerFactory);
        var sharedEm = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        JpaRepositoryFactory repositories = new JpaRepositoryFactory(sharedEm);
        repository = transactional(repositories.getRepository(ProductCategoryRepository.class), transactions);
        storage = new JpaProductCategoryStorageAdapter(repository, Clock.fixed(FIRST_SAVE, ZoneOffset.UTC));

        executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                + " updated_at, username, version, token_version)"
                + " VALUES (" + OWNER_ID + ", 'x', 'USER', 1, now(), now(), 'category_probe_" + OWNER_ID + "', 0, 1)");
        merchantId = insertMerchant();
    }

    @AfterEach
    void tearDown() {
        // 顺序即依赖方向：商品引用分类与商户、子分类引用父分类、商户引用账号。
        executeSql("DELETE FROM commerce.product WHERE merchant_id = " + merchantId);
        executeSql("DELETE FROM commerce.product_category WHERE slug LIKE 'it-%' AND parent_id IS NOT NULL");
        executeSql("DELETE FROM commerce.product_category WHERE slug LIKE 'it-%'");
        executeSql("DELETE FROM commerce.merchant WHERE owner_user_id = " + OWNER_ID);
        executeSql("DELETE FROM identity.user_account WHERE id = " + OWNER_ID);
        entityManagerFactory.close();
    }

    @Test
    void savingAssignsAnIdAndRoundTripsEveryField() {
        ProductCategory saved = storage.save(
                ProductCategory.create("it-acrylic", "亚克力", "立牌与挂件", null, 7));

        assertThat(saved.id()).isPositive();
        ProductCategory reloaded = storage.findById(saved.id()).orElseThrow();
        assertThat(reloaded.slug()).isEqualTo("it-acrylic");
        assertThat(reloaded.displayName()).isEqualTo("亚克力");
        assertThat(reloaded.description()).isEqualTo("立牌与挂件");
        assertThat(reloaded.position()).isEqualTo(7);
        assertThat(reloaded.active()).isTrue();
        assertThat(reloaded.isRoot()).isTrue();
    }

    @Test
    void findAllIncludesInactiveAndOrdersByPositionThenId() {
        ProductCategory first = storage.save(ProductCategory.create("it-b", "乙", null, null, 0));
        ProductCategory second = storage.save(ProductCategory.create("it-a", "甲", null, null, 0));
        storage.save(ProductCategory.create("it-c", "丙", null, null, 5));
        // 停用的也要出现在 findAll 里——后台管理的就是全量；findActive 则不该有它
        first.deactivate();
        storage.save(first);

        List<ProductCategory> all = storage.findAll().stream()
                .filter(c -> c.slug().startsWith("it-")).toList();
        // position 相同按 id：先建的在先
        assertThat(second.id()).isGreaterThan(first.id());
        assertThat(all).extracting(ProductCategory::slug)
                .containsExactly("it-b", "it-a", "it-c");
        assertThat(storage.findActive()).extracting(ProductCategory::slug)
                .doesNotContain("it-b");
    }

    @Test
    void updatedAtAdvancesOnEverySaveWhileCreatedAtStaysWithTheDatabase() {
        ProductCategory saved = storage.save(ProductCategory.create("it-clock", "时钟", null, null, 0));
        assertThat(readTimestamp(saved.id(), "updated_at")).isEqualTo(FIRST_SAVE);

        // 换一个小时后的时钟再存一次：updated_at 由适配器写，必须跟着走
        ProductCategoryPersistencePort laterStorage = new JpaProductCategoryStorageAdapter(
                repository, Clock.fixed(SECOND_SAVE, ZoneOffset.UTC));
        saved.update("it-clock", "时钟（改名）", null, 0);
        laterStorage.save(saved);

        assertThat(readTimestamp(saved.id(), "updated_at")).isEqualTo(SECOND_SAVE);
        // created_at 是数据库默认值（真实当前时间），既不该等于也不该被改成适配器的时钟
        assertThat(readTimestamp(saved.id(), "created_at")).isAfter(SECOND_SAVE);
    }

    @Test
    void versionIncrementsOnEverySave() {
        ProductCategory saved = storage.save(ProductCategory.create("it-version", "版本", null, null, 0));
        assertThat(readLong(saved.id(), "version")).isZero();

        saved.update("it-version", "版本（改名）", null, 0);
        storage.save(saved);

        assertThat(readLong(saved.id(), "version")).isEqualTo(1L);
    }

    // ------------------------------------------------------------------
    // 数据库层的兜底：绕过领域层写入时，约束仍然必须拦下来
    // ------------------------------------------------------------------

    @Test
    void theDatabaseRefusesADuplicateSlug() {
        executeSql("INSERT INTO commerce.product_category (slug, display_name) VALUES ('it-duplicate', '原分类')");
        assertThatThrownBy(() -> executeSql(
                "INSERT INTO commerce.product_category (slug, display_name)"
                        + " VALUES ('it-duplicate', '撞标识')"))
                .hasMessageContaining("uk_product_category_slug");
    }

    @Test
    void theDatabaseRefusesACategoryThatIsItsOwnParent() {
        assertThatThrownBy(() -> executeSql(
                "INSERT INTO commerce.product_category (id, parent_id, slug, display_name)"
                        + " VALUES (999901, 999901, 'it-self', '自指')"))
                .hasMessageContaining("ck_product_category_not_self_parent");
    }

    @Test
    void theDatabaseRefusesToDeleteAParentThatStillHasChildren() {
        ProductCategory parent = storage.save(ProductCategory.create("it-parent", "父", null, null, 0));
        storage.save(ProductCategory.create("it-child", "子", null, parent.id(), 0));

        // RESTRICT 而非 CASCADE：删掉父分类不该静默带走整棵子树
        assertThatThrownBy(() -> executeSql(
                "DELETE FROM commerce.product_category WHERE id = " + parent.id()))
                .hasMessageContaining("fk_product_category_parent");
    }

    @Test
    void deletingACategoryLeavesItsProductsUncategorized() {
        ProductCategory category = storage.save(ProductCategory.create("it-gone", "将删", null, null, 0));
        long productId = insertProduct(category.id());

        storage.deleteById(category.id());

        // 分类被删时商品不该跟着消失，落回「未分类」即可
        assertThat(readProductCategory(productId)).isNull();
        assertThat(storage.findById(category.id())).isEmpty();
    }

    private long insertMerchant() {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                    + " VALUES (" + OWNER_ID + ", '分类测试商户') RETURNING id");
            try (ResultSet rs = statement.getResultSet()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private long insertProduct(long categoryId) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO commerce.product (merchant_id, category_id, title)"
                    + " VALUES (" + merchantId + ", " + categoryId + ", '分类下的商品') RETURNING id");
            try (ResultSet rs = statement.getResultSet()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private Instant readTimestamp(long categoryId, String column) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT " + column
                     + " FROM commerce.product_category WHERE id = " + categoryId)) {
            rs.next();
            return rs.getTimestamp(1).toInstant();
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private long readLong(long categoryId, String column) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT " + column
                     + " FROM commerce.product_category WHERE id = " + categoryId)) {
            rs.next();
            return rs.getLong(1);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private Long readProductCategory(long productId) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT category_id FROM commerce.product WHERE id = " + productId)) {
            rs.next();
            return (Long) rs.getObject(1);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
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
