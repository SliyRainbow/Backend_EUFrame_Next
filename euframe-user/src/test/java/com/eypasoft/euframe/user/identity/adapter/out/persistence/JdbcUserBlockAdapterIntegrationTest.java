package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcUserBlockAdapterIntegrationTest {
    private static final long USER_A = 9_731_001L;
    private static final long USER_B = 9_731_002L;
    private static final long USER_C = 9_731_003L;
    private static final List<Long> USERS = List.of(USER_A, USER_B, USER_C);

    private JdbcTemplate jdbc;
    private JdbcUserBlockAdapter blocks;
    private JdbcFollowStorageAdapter follows;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        blocks = new JdbcUserBlockAdapter(jdbc);
        follows = new JdbcFollowStorageAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        USERS.forEach(this::seedUser);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void supportsDirectionalAndBidirectionalLookupsAndBlockedIdListing() {
        assertThat(blocks.exists(USER_A, USER_B)).isFalse();
        assertThat(blocks.existsBetween(USER_A, USER_B)).isFalse();
        assertThat(blocks.findBlockedUserIds(USER_A, 100)).isEmpty();

        blocks.insert(USER_A, USER_B);
        blocks.insert(USER_A, USER_C);

        assertThat(blocks.exists(USER_A, USER_B)).isTrue();
        assertThat(blocks.exists(USER_B, USER_A)).isFalse();
        assertThat(blocks.existsBetween(USER_A, USER_B)).isTrue();
        assertThat(blocks.existsBetween(USER_B, USER_A)).isTrue();
        assertThat(blocks.existsBetween(USER_B, USER_C)).isFalse();
        assertThat(blocks.findBlockedUserIds(USER_A, 100)).containsExactlyInAnyOrder(USER_B, USER_C);
        assertThat(blocks.findBlockedUserIds(USER_A, 1)).hasSize(1);
        assertThat(blocks.findBlockerIdsForBlocked(List.of(USER_A, USER_B, USER_C), USER_B))
                .containsExactly(USER_A);
        assertThat(blocks.findBlockerIdsForBlocked(List.of(USER_B, USER_C), USER_A)).isEmpty();
        assertThat(blocks.findBlockerIdsForBlocked(List.of(), USER_B)).isEmpty();

        blocks.insert(USER_C, USER_B);
        assertThat(blocks.findBlockerIdsForBlocked(List.of(USER_A, USER_B, USER_C), USER_B))
                .containsExactlyInAnyOrder(USER_A, USER_C);

        blocks.delete(USER_A, USER_B);
        assertThat(blocks.existsBetween(USER_A, USER_B)).isFalse();
        assertThat(blocks.findBlockedUserIds(USER_A, 100)).containsExactly(USER_C);
        assertThat(blocks.findBlockerIdsForBlocked(List.of(USER_A, USER_C), USER_B))
                .containsExactly(USER_C);
    }

    @Test
    void mutualUnfollowDeletesBothDirectionsWithoutAffectingOtherUsers() {
        assertThat(follows.follow(USER_A, USER_B)).isTrue();
        assertThat(follows.follow(USER_B, USER_A)).isTrue();
        assertThat(follows.follow(USER_A, USER_C)).isTrue();

        assertThat(follows.unfollow(USER_A, USER_B)).isTrue();
        assertThat(follows.unfollow(USER_B, USER_A)).isTrue();

        assertThat(follows.profileSummary(USER_B, USER_A).viewerFollowsTarget()).isFalse();
        assertThat(follows.profileSummary(USER_A, USER_B).viewerFollowsTarget()).isFalse();
        assertThat(follows.profileSummary(USER_C, USER_A).viewerFollowsTarget()).isTrue();
    }

    private void seedUser(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, email, password, role, status, created_at, updated_at, version, token_version
                ) VALUES (?, ?, ?, 'hash', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "blk-" + id, "blk-" + id + "@test.local");
    }

    private void cleanup() {
        jdbc.update("DELETE FROM identity.user_block WHERE blocker_id IN (?, ?, ?) OR blocked_id IN (?, ?, ?)",
                USER_A, USER_B, USER_C, USER_A, USER_B, USER_C);
        jdbc.update("DELETE FROM identity.user_follow WHERE follower_id IN (?, ?, ?) OR following_id IN (?, ?, ?)",
                USER_A, USER_B, USER_C, USER_A, USER_B, USER_C);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?, ?)", USER_A, USER_B, USER_C);
    }
}
