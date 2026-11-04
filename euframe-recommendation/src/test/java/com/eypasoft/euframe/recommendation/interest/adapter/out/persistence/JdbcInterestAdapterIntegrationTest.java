package com.eypasoft.euframe.recommendation.interest.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 兴趣引导的选项、他选的兴趣、引导答过没有，在真 PostgreSQL 上。 */
class JdbcInterestAdapterIntegrationTest {
    private static final long USER = 9_791_101L;
    private static final long T1 = 9_791_301L;
    private static final long T2 = 9_791_302L;
    private static final long T3 = 9_791_303L;
    private static final Instant T0 = Instant.parse("2026-09-25T06:00:00Z");

    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private JdbcInterestAdapter interests;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        interests = new JdbcInterestAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, password, role, status,
                                                   created_at, updated_at, version, token_version)
                VALUES (?, ?, 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, USER, "interest-" + USER);
        for (long tag : List.of(T1, T2, T3)) {
            jdbc.update("INSERT INTO content.tag (id, name, normalized_name) VALUES (?, ?, ?)",
                    tag, "interest-" + tag, "interest-" + tag);
        }
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void optionsAreReplacedWholesaleInTheGivenOrder() {
        replaceOptions(List.of(T3, T1, T2));
        assertThat(interests.findOptionTagIds()).containsExactly(T3, T1, T2);

        replaceOptions(List.of(T2));
        assertThat(interests.findOptionTagIds()).containsExactly(T2);

        replaceOptions(List.of());
        assertThat(interests.findOptionTagIds()).isEmpty();
    }

    @Test
    void replacingDeclaredInterestsKeepsTheTimeOfOnesAlreadyThere() {
        interests.replaceDeclared(USER, List.of(T1, T2), T0);
        interests.replaceDeclared(USER, List.of(T3, T2), T0.plusSeconds(60));

        // T1 去掉了；T2 还是最早选的那一刻，排在新选的 T3 前面
        assertThat(interests.findDeclaredTagIds(USER)).containsExactly(T2, T3);
        assertThat(jdbc.queryForObject("""
                SELECT declared_at FROM recommendation.declared_interest WHERE user_id = ? AND tag_id = ?
                """, OffsetDateTime.class, USER, T2).toInstant()).isEqualTo(T0);

        interests.deleteDeclared(USER, List.of(T3));
        interests.deleteDeclared(USER, List.of());
        assertThat(interests.findDeclaredTagIds(USER)).containsExactly(T2);

        interests.replaceDeclared(USER, List.of(), T0);
        assertThat(interests.findDeclaredTagIds(USER)).isEmpty();
    }

    @Test
    void onboardingStaysAnsweredOnceItIs() {
        assertThat(interests.isOnboardingAnswered(USER)).isFalse();

        interests.markOnboardingAnswered(USER, T0);
        interests.markOnboardingAnswered(USER, T0.plusSeconds(60));

        assertThat(interests.isOnboardingAnswered(USER)).isTrue();
    }

    @Test
    void deletingATagOrTheAccountCleansUpAfterIt() {
        replaceOptions(List.of(T1, T2));
        interests.replaceDeclared(USER, List.of(T1), T0);
        interests.markOnboardingAnswered(USER, T0);

        jdbc.update("DELETE FROM content.tag WHERE id = ?", T1);
        assertThat(interests.findOptionTagIds()).containsExactly(T2);
        assertThat(interests.findDeclaredTagIds(USER)).isEmpty();

        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", USER);
        assertThat(interests.isOnboardingAnswered(USER)).isFalse();
    }

    /** 选项整份替换要先锁表，得在事务里调用（生产上由用例的 @Transactional 提供）。 */
    private void replaceOptions(List<Long> tagIds) {
        transactions.executeWithoutResult(status -> interests.replaceOptions(tagIds));
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.tag WHERE id IN (?, ?, ?)", T1, T2, T3);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", USER);
    }
}
