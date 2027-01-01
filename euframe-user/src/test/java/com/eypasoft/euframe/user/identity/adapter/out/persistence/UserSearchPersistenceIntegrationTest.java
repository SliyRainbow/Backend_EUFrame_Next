package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.api.AccountStatus;
import com.eypasoft.euframe.user.identity.domain.IdentityAccount;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** PostgreSQL persistence verification for split empty-keyword browse and keyword user search. */
class UserSearchPersistenceIntegrationTest {
    private static final String PREFIX = "usr-search-split-";

    private LocalContainerEntityManagerFactoryBean factory;
    private JpaIdentityAccountAdapter accounts;
    private TransactionTemplate tx;
    private JdbcTemplate jdbc;
    private final List<Long> createdIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(User.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of("hibernate.physical_naming_strategy",
                "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));
        factory.afterPropertiesSet();
        var repositories = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(factory.getObject()));
        accounts = new JpaIdentityAccountAdapter(repositories.getRepository(UserRepository.class));
        var manager = new JpaTransactionManager(factory.getObject());
        manager.setDataSource(source);
        tx = new TransactionTemplate(manager);
    }

    @AfterEach
    void tearDown() {
        if (jdbc != null) {
            for (Long id : createdIds) {
                jdbc.update("DELETE FROM identity.user_account WHERE id = ?", id);
            }
        }
        createdIds.clear();
        if (factory != null) {
            factory.destroy();
        }
    }

    @Test
    void emptyAndWhitespacePublicBrowseReturnsActiveUsersDescendingByIdWithPagination() {
        IdentityAccount active1 = saveUser(PREFIX + "a1", "Active One", PREFIX + "a1@example.test", AccountStatus.ACTIVE);
        IdentityAccount banned = saveUser(PREFIX + "b1", "Banned One", PREFIX + "b1@example.test", AccountStatus.BANNED);
        IdentityAccount system = saveUser(PREFIX + "s1", "System One", PREFIX + "s1@example.test", AccountStatus.SYSTEM);
        IdentityAccount active2 = saveUser(PREFIX + "a2", "Active Two", PREFIX + "a2@example.test", AccountStatus.ACTIVE);
        IdentityAccount active3 = saveUser(PREFIX + "a3", null, PREFIX + "a3@example.test", AccountStatus.ACTIVE);

        PageResult<IdentityAccount> page0 = tx.execute(status -> accounts.searchPublicUsers("", new PageWindow(0, 2)));
        PageResult<IdentityAccount> whitespacePage0 = tx.execute(status -> accounts.searchPublicUsers("   ", new PageWindow(0, 2)));
        PageResult<IdentityAccount> page1 = tx.execute(status -> accounts.searchPublicUsers(null, new PageWindow(1, 2)));

        assertThat(page0.content()).extracting(IdentityAccount::getId)
                .containsExactly(active3.getId(), active2.getId());
        assertThat(whitespacePage0.content()).extracting(IdentityAccount::getId)
                .containsExactly(active3.getId(), active2.getId());
        assertThat(page1.content().getFirst().getId()).isEqualTo(active1.getId());
        assertThat(page0.content()).extracting(IdentityAccount::getId)
                .doesNotContain(banned.getId(), system.getId());
        assertThat(page1.content()).extracting(IdentityAccount::getId)
                .doesNotContain(banned.getId(), system.getId());
    }

    @Test
    void publicKeywordSearchRanksExactPrefixAndSubstringMatchesCaseInsensitively() {
        String token = "kestrel917";
        IdentityAccount containsOlder = saveUser(PREFIX + "mid1", "Alpha " + token + " Tail", PREFIX + "m1@example.test", AccountStatus.ACTIVE);
        IdentityAccount containsNewer = saveUser(PREFIX + "x" + token + "y", null, PREFIX + "m2@example.test", AccountStatus.ACTIVE);
        IdentityAccount prefixOlder = saveUser(token + "_alpha", "Other", PREFIX + "p1@example.test", AccountStatus.ACTIVE);
        IdentityAccount prefixNewer = saveUser(PREFIX + "p2", token.toUpperCase() + " Beta", PREFIX + "p2@example.test", AccountStatus.ACTIVE);
        IdentityAccount exactOlder = saveUser(token, "Different", PREFIX + "e1@example.test", AccountStatus.ACTIVE);
        IdentityAccount exactNewer = saveUser(PREFIX + "e2", token.toUpperCase(), PREFIX + "e2@example.test", AccountStatus.ACTIVE);
        IdentityAccount bannedExact = saveUser(PREFIX + "e3", token, PREFIX + "e3@example.test", AccountStatus.BANNED);

        PageResult<IdentityAccount> result = tx.execute(status -> accounts.searchPublicUsers("  " + token.toUpperCase() + " ", new PageWindow(0, 10)));

        assertThat(result.content()).extracting(IdentityAccount::getId)
                .containsExactly(
                        exactNewer.getId(),
                        exactOlder.getId(),
                        prefixNewer.getId(),
                        prefixOlder.getId(),
                        containsNewer.getId(),
                        containsOlder.getId()
                );
        assertThat(result.content()).extracting(IdentityAccount::getId).doesNotContain(bannedExact.getId());
        assertThat(result.totalElements()).isEqualTo(6);
    }

    @Test
    void sqlWildcardsAreTreatedLiterallyInPublicAndAdminSearch() {
        IdentityAccount literalPercent = saveUser(PREFIX + "pct1", "Rate 100% Real", PREFIX + "pct1@example.test", AccountStatus.ACTIVE);
        IdentityAccount literalUnderscore = saveUser(PREFIX + "und_1", "Alpha_One", PREFIX + "und1@example.test", AccountStatus.ACTIVE);
        saveUser(PREFIX + "plain1", "Rate 1000 Real", PREFIX + "plain1@example.test", AccountStatus.ACTIVE);
        saveUser(PREFIX + "plain2", "AlphaXOne", PREFIX + "plain2@example.test", AccountStatus.ACTIVE);

        PageResult<IdentityAccount> publicPercent = tx.execute(status -> accounts.searchPublicUsers("100%", new PageWindow(0, 10)));
        PageResult<IdentityAccount> publicUnderscore = tx.execute(status -> accounts.searchPublicUsers("alpha_one", new PageWindow(0, 10)));
        PageResult<IdentityAccount> adminPercent = tx.execute(status -> accounts.searchAdminUsers("100%", new PageWindow(0, 10)));
        PageResult<IdentityAccount> adminUnderscore = tx.execute(status -> accounts.searchAdminUsers("und_1", new PageWindow(0, 10)));

        assertThat(publicPercent.content()).extracting(IdentityAccount::getId).containsExactly(literalPercent.getId());
        assertThat(publicUnderscore.content()).extracting(IdentityAccount::getId).containsExactly(literalUnderscore.getId());
        assertThat(adminPercent.content()).extracting(IdentityAccount::getId).containsExactly(literalPercent.getId());
        assertThat(adminUnderscore.content()).extracting(IdentityAccount::getId).containsExactly(literalUnderscore.getId());
    }

    @Test
    void adminBrowseAndKeywordSearchIncludeAllStatusesAndMatchEmailUsernameAndNickname() {
        String emailToken = "adm-mail-8821";
        IdentityAccount active = saveUser(PREFIX + "adm1", "Admin Nick " + emailToken, PREFIX + "adm1@example.test", AccountStatus.ACTIVE);
        IdentityAccount banned = saveUser(PREFIX + "adm2", "Regular", emailToken.toUpperCase() + "@example.test", AccountStatus.BANNED);
        IdentityAccount system = saveUser(PREFIX + emailToken, null, PREFIX + "adm3@example.test", AccountStatus.SYSTEM);

        PageResult<IdentityAccount> browse = tx.execute(status -> accounts.searchAdminUsers("  ", new PageWindow(0, 3)));
        PageResult<IdentityAccount> byKeyword = tx.execute(status -> accounts.searchAdminUsers(" " + emailToken.toUpperCase() + " ", new PageWindow(0, 10)));

        assertThat(browse.content()).extracting(IdentityAccount::getId)
                .containsExactly(system.getId(), banned.getId(), active.getId());
        assertThat(byKeyword.content()).extracting(IdentityAccount::getId)
                .containsExactly(system.getId(), banned.getId(), active.getId());
        assertThat(byKeyword.totalElements()).isEqualTo(3);
    }

    @Test
    void activeUserPaginationAndCountQueriesUsePartialActiveIdIndex() {
        String bulkPrefix = PREFIX + "plan-";
        try {
            jdbc.update("""
                    INSERT INTO identity.user_account
                        (username, email, password, role, status, created_at, updated_at)
                    SELECT ? || n, ? || n || '@example.test', 'hashed-secret', 'USER',
                           CASE WHEN n % 5 = 0 THEN 0 ELSE 1 END,
                           now(), now()
                    FROM generate_series(1, 1000) n
                    """, bulkPrefix, bulkPrefix);
            jdbc.execute("VACUUM ANALYZE identity.user_account");

            String pagePlan = String.join("\n", jdbc.queryForList("""
                    EXPLAIN (ANALYZE, BUFFERS)
                    SELECT * FROM identity.user_account
                    WHERE status = 1
                    ORDER BY id DESC
                    LIMIT 20 OFFSET 0
                    """, String.class));
            String countPlan = String.join("\n", jdbc.queryForList("""
                    EXPLAIN (ANALYZE, BUFFERS)
                    SELECT COUNT(*) FROM identity.user_account
                    WHERE status = 1
                    """, String.class));

            assertThat(pagePlan)
                    .as("Page query EXPLAIN (ANALYZE, BUFFERS):\n%s", pagePlan)
                    .contains("idx_user_account_active_id")
                    .doesNotContain("Seq Scan")
                    .doesNotContain("Sort");
            assertThat(countPlan)
                    .as("Count query EXPLAIN (ANALYZE, BUFFERS):\n%s", countPlan)
                    .contains("Index Only Scan using idx_user_account_active_id")
                    .doesNotContain("Seq Scan");
        } finally {
            jdbc.update("DELETE FROM identity.user_account WHERE username LIKE ?", bulkPrefix + "%");
        }
    }

    private IdentityAccount saveUser(String username, String nickname, String email, AccountStatus status) {
        IdentityAccount account = new IdentityAccount();
        account.setUsername(username);
        account.setNickname(nickname);
        account.setEmail(email);
        account.setPassword("hashed-secret");
        account.setRole("USER");
        account.setStatus(status.code());
        IdentityAccount saved = tx.execute(txStatus -> accounts.save(account));
        createdIds.add(saved.getId());
        return saved;
    }
}
