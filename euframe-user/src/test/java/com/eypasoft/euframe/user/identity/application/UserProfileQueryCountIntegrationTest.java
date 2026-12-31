package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.decoration.adapter.out.persistence.DecorationPersistence;
import com.eypasoft.euframe.user.decoration.domain.CatalogItem;
import com.eypasoft.euframe.user.decoration.domain.DecorationLook;
import com.eypasoft.euframe.user.decoration.domain.OwnedItem;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.ExternalAccount;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.ExternalAccountRepository;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.JdbcFollowStorageAdapter;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.JpaExternalAccountAdapter;
import com.eypasoft.euframe.user.identity.application.port.out.FollowQueryPort;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Regression test verifying consolidated profile read adapters execute a single SQL statement
 * for follow summary, bound external providers, and worn decorations with joined catalog items.
 */
class UserProfileQueryCountIntegrationTest {
    private static final long TARGET_USER = 9_720_001L;
    private static final long VIEWER_USER = 9_720_002L;
    private static final long OTHER_USER = 9_720_003L;
    private static final Instant NOW = Instant.parse("2026-10-01T12:00:00Z");

    private JdbcTemplate jdbc;
    private DataSource rawDataSource;
    private final List<String> executedSql = new ArrayList<>();
    private DataSource recordingDataSource;
    private final List<Long> createdCatalogItems = new ArrayList<>();

    @BeforeEach
    void setUp() {
        rawDataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(rawDataSource);
        recordingDataSource = recordingDataSource(rawDataSource, executedSql);
        cleanup();
        for (long userId : List.of(TARGET_USER, VIEWER_USER, OTHER_USER)) {
            jdbc.update("""
                    INSERT INTO identity.user_account (
                        id, username, password, role, status,
                        created_at, updated_at, version, token_version
                    ) VALUES (?, ?, 'x', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                    """, userId, "profile_qcount_" + userId);
        }
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void followProfileSummaryFetchesCountsAndMutualFlagsInOneSqlStatement() {
        jdbc.update("INSERT INTO identity.user_follow (follower_id, following_id) VALUES (?, ?), (?, ?), (?, ?)",
                VIEWER_USER, TARGET_USER,
                TARGET_USER, VIEWER_USER,
                OTHER_USER, TARGET_USER);
        var follows = new JdbcFollowStorageAdapter(new NamedParameterJdbcTemplate(recordingDataSource));

        executedSql.clear();
        FollowQueryPort.ProfileFollowSummary viewerSummary = follows.profileSummary(TARGET_USER, VIEWER_USER);
        assertThat(viewerSummary.followerCount()).isEqualTo(2L);
        assertThat(viewerSummary.followingCount()).isEqualTo(1L);
        assertThat(viewerSummary.viewerFollowsTarget()).isTrue();
        assertThat(viewerSummary.targetFollowsViewer()).isTrue();
        assertThat(viewerSummary.isMutual()).isTrue();
        assertThat(executedSql).hasSize(1);

        executedSql.clear();
        FollowQueryPort.ProfileFollowSummary selfSummary = follows.profileSummary(TARGET_USER, TARGET_USER);
        assertThat(selfSummary.followerCount()).isEqualTo(2L);
        assertThat(selfSummary.followingCount()).isEqualTo(1L);
        assertThat(selfSummary.viewerFollowsTarget()).isFalse();
        assertThat(selfSummary.targetFollowsViewer()).isFalse();
        assertThat(executedSql).hasSize(1);
    }

    @Test
    void externalAccountBoundProvidersFetchesAllBindingsInOneSqlStatement() {
        jdbc.update("""
                INSERT INTO identity.external_account (user_id, provider, provider_user_id, created_at, updated_at)
                VALUES (?, 'QQ', 'qq-openid-1', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
                       (?, 'WECHAT', 'wx-openid-1', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, TARGET_USER, TARGET_USER);

        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(recordingDataSource);
        factory.setPackagesToScan(ExternalAccount.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of(
                "hibernate.physical_naming_strategy",
                "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));
        factory.afterPropertiesSet();
        EntityManagerFactory emf = factory.getObject();
        try {
            PlatformTransactionManager txManager = new JpaTransactionManager(emf);
            EntityManager em = SharedEntityManagerCreator.createSharedEntityManager(emf);
            JpaRepositoryFactory repos = new JpaRepositoryFactory(em);
            ExternalAccountRepository rawRepo = repos.getRepository(ExternalAccountRepository.class);
            ProxyFactory proxyFactory = new ProxyFactory(rawRepo);
            proxyFactory.addAdvice(new TransactionInterceptor(txManager, new AnnotationTransactionAttributeSource()));
            ExternalAccountRepository repo = (ExternalAccountRepository) proxyFactory.getProxy();
            JpaExternalAccountAdapter adapter = new JpaExternalAccountAdapter(repo);

            executedSql.clear();
            Set<String> providers = adapter.boundProviders(TARGET_USER);
            assertThat(providers).containsExactlyInAnyOrder("QQ", "WECHAT");
            assertThat(executedSql).hasSize(1);
        } finally {
            emf.close();
        }
    }

    @Test
    void wardrobeFindWornJoinsCatalogItemsInOneSqlStatement() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        try (DecorationPersistence persistence = DecorationPersistence.open(recordingDataSource, clock)) {
            CatalogItem frame = persistence.catalog().save(new CatalogItem(
                    CatalogItem.UNSAVED_ID,
                    DecorationKind.AVATAR_FRAME,
                    "Star Frame",
                    "Joined frame",
                    new DecorationLook.AvatarFrame("/api/v1/media/9001/content"),
                    new WalletPrice(100L, null),
                    null,
                    true,
                    1
            ));
            createdCatalogItems.add(frame.id());
            persistence.wardrobe().saveOwned(new OwnedItem(TARGET_USER, frame.id(), NOW.minusSeconds(60), null));
            persistence.wardrobe().equip(TARGET_USER, DecorationKind.AVATAR_FRAME, frame.id());

            executedSql.clear();
            Map<Long, List<CatalogItem>> worn = persistence.wardrobe().findWorn(List.of(TARGET_USER), NOW);
            assertThat(worn.get(TARGET_USER)).hasSize(1);
            assertThat(worn.get(TARGET_USER).getFirst().id()).isEqualTo(frame.id());
            assertThat(worn.get(TARGET_USER).getFirst().name()).isEqualTo("Star Frame");
            assertThat(executedSql).hasSize(1);
            assertThat(executedSql.getFirst()).contains("decoration.catalog_item");
        }
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM identity.user_follow WHERE follower_id IN (?, ?, ?) OR following_id IN (?, ?, ?)",
                TARGET_USER, VIEWER_USER, OTHER_USER, TARGET_USER, VIEWER_USER, OTHER_USER);
        jdbc.update("DELETE FROM identity.external_account WHERE user_id IN (?, ?, ?)",
                TARGET_USER, VIEWER_USER, OTHER_USER);
        jdbc.update("DELETE FROM decoration.equipped_item WHERE user_id IN (?, ?, ?)",
                TARGET_USER, VIEWER_USER, OTHER_USER);
        jdbc.update("DELETE FROM decoration.owned_item WHERE user_id IN (?, ?, ?)",
                TARGET_USER, VIEWER_USER, OTHER_USER);
        for (long itemId : createdCatalogItems) {
            jdbc.update("DELETE FROM decoration.catalog_item WHERE id = ?", itemId);
        }
        createdCatalogItems.clear();
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?, ?)",
                TARGET_USER, VIEWER_USER, OTHER_USER);
    }

    private static DataSource recordingDataSource(DataSource delegate, List<String> sqlLog) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && result instanceof Connection connection) {
                        return Proxy.newProxyInstance(
                                Connection.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
                                (cProxy, cMethod, cArgs) -> {
                                    if ("prepareStatement".equals(cMethod.getName())
                                            && cArgs != null && cArgs.length > 0 && cArgs[0] instanceof String sql) {
                                        sqlLog.add(sql);
                                    }
                                    return cMethod.invoke(connection, cArgs);
                                });
                    }
                    return result;
                });
    }
}
