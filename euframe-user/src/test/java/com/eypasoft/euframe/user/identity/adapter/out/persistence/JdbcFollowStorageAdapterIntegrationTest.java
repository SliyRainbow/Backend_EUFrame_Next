package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcFollowStorageAdapterIntegrationTest {
    private static final long FOLLOWER = 9_730_001L;
    private static final long EARLY = 9_730_002L;
    private static final long LATE = 9_730_003L;
    private static final long BANNED = 9_730_004L;
    private static final long UNRELATED_FOLLOWER = 9_730_005L;
    private static final List<Long> USERS = List.of(FOLLOWER, EARLY, LATE, BANNED, UNRELATED_FOLLOWER);
    private static final Instant T = Instant.parse("2026-09-01T00:00:00Z");

    private JdbcTemplate jdbc;
    private JdbcFollowStorageAdapter adapter;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        adapter = new JdbcFollowStorageAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        USERS.forEach(id -> seedUser(id, id == BANNED ? 0 : 1));
        follow(FOLLOWER, EARLY, T);
        follow(FOLLOWER, BANNED, T.plusSeconds(1));
        follow(FOLLOWER, LATE, T.plusSeconds(2));
        follow(UNRELATED_FOLLOWER, EARLY, T.plusSeconds(3));
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void returnsActiveFollowedAccountsMostRecentlyFollowedFirst() {
        assertThat(adapter.findFollowedActiveAccountIds(FOLLOWER, 10)).containsExactly(LATE, EARLY);
    }

    @Test
    void honoursTheLimit() {
        assertThat(adapter.findFollowedActiveAccountIds(FOLLOWER, 1)).containsExactly(LATE);
    }

    @Test
    void someoneWhoFollowsNobodyGetsNothing() {
        assertThat(adapter.findFollowedActiveAccountIds(LATE, 10)).isEmpty();
    }

    @Test
    void followingTwiceLeavesOneRelationAndKeepsTheOriginalFollowTime() {
        assertThat(adapter.follow(LATE, EARLY)).isTrue();
        Instant firstFollowedAt = followedAt(LATE, EARLY);

        assertThat(adapter.follow(LATE, EARLY)).isTrue();

        assertThat(relations(LATE, EARLY)).isEqualTo(1);
        // 重复关注不能把人顶到「最近关注」的最前面
        assertThat(followedAt(LATE, EARLY)).isEqualTo(firstFollowedAt);
    }

    @Test
    void followingAnAccountThatDoesNotExistChangesNothingAndSaysSo() {
        assertThat(adapter.follow(FOLLOWER, 9_730_999L)).isFalse();

        assertThat(relations(FOLLOWER, 9_730_999L)).isZero();
    }

    /** 封禁账号不接受新的关注（已有的关系留着）；系统占位账号同理。 */
    @Test
    void onlyActiveAccountsCanBeNewlyFollowed() {
        assertThat(adapter.follow(LATE, BANNED)).isFalse();
        assertThat(relations(LATE, BANNED)).isZero();
        // 封禁前就有的关系：再关注一次仍算成功，不会因为封禁把它删掉
        assertThat(adapter.follow(FOLLOWER, BANNED)).isTrue();

        jdbc.update("UPDATE identity.user_account SET status = 2 WHERE id = ?", EARLY);
        assertThat(adapter.follow(LATE, EARLY)).isFalse();
    }

    @Test
    void unfollowingReportsWhetherThereWasARelationToRemove() {
        assertThat(adapter.unfollow(FOLLOWER, EARLY)).isTrue();
        assertThat(adapter.unfollow(FOLLOWER, EARLY)).isFalse();

        assertThat(relations(FOLLOWER, EARLY)).isZero();
        // 只删这一对，别人对同一个人的关注不受影响
        assertThat(relations(UNRELATED_FOLLOWER, EARLY)).isEqualTo(1);
    }

    private int relations(long follower, long following) {
        return jdbc.queryForObject("SELECT count(*) FROM identity.user_follow WHERE follower_id = ? AND following_id = ?",
                Integer.class, follower, following);
    }

    private Instant followedAt(long follower, long following) {
        return jdbc.queryForObject("SELECT created_at FROM identity.user_follow WHERE follower_id = ? AND following_id = ?",
                Timestamp.class, follower, following).toInstant();
    }

    private void follow(long follower, long following, Instant at) {
        jdbc.update("INSERT INTO identity.user_follow (follower_id, following_id, created_at) VALUES (?, ?, ?)",
                follower, following, Timestamp.from(at));
    }

    private void seedUser(long id, int status) {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status, created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'integration-test', 'USER', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "follow-storage-" + id, status);
    }

    private void cleanup() {
        String ids = USERS.stream().map(String::valueOf).reduce((a, b) -> a + "," + b).orElseThrow();
        jdbc.update("DELETE FROM identity.user_follow WHERE follower_id IN (" + ids + ") OR following_id IN (" + ids + ")");
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (" + ids + ")");
    }
}
