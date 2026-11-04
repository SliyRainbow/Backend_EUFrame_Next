package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort.FollowResult;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 版块关注的真库行为：关注、取消都是幂等的（接口是 PUT / DELETE，不是翻转），
 * 关注数按实际增删的行数调整——重复关注不翻倍，重复取消不减成负数；隐藏的版块不接受关注。
 */
class JdbcForumBoardFollowIntegrationTest {
    private static final long BOARD_ID = 9_500_401L;
    private static final long HIDDEN_BOARD_ID = 9_500_402L;
    private static final long USER_ID = 9_500_501L;

    private JdbcTemplate jdbc;
    private JdbcForumBoardAdapter adapter;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        adapter = new JdbcForumBoardAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'integration-test', 'USER', 1,
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, USER_ID, "board-follower-" + USER_ID);
        seedBoard(BOARD_ID, "follow-probe", "ACTIVE");
        seedBoard(HIDDEN_BOARD_ID, "follow-probe-hidden", "HIDDEN");
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void followingTwiceKeepsOneFollowAndCountsItOnce() {
        assertEquals(Optional.of(new FollowResult(true, 1)), adapter.addFollow(BOARD_ID, USER_ID));
        assertEquals(Optional.of(new FollowResult(true, 1)), adapter.addFollow(BOARD_ID, USER_ID));
        assertEquals(1, followRows());
    }

    @Test
    void unfollowingTwiceNeverTakesTheCountBelowZero() {
        adapter.addFollow(BOARD_ID, USER_ID);

        assertEquals(Optional.of(new FollowResult(false, 0)), adapter.removeFollow(BOARD_ID, USER_ID));
        assertEquals(Optional.of(new FollowResult(false, 0)), adapter.removeFollow(BOARD_ID, USER_ID));
        assertEquals(0, followRows());
    }

    @Test
    void aHiddenBoardTakesNoFollow() {
        assertEquals(Optional.empty(), adapter.addFollow(HIDDEN_BOARD_ID, USER_ID));
        assertEquals(Optional.empty(), adapter.removeFollow(HIDDEN_BOARD_ID, USER_ID));
    }

    private int followRows() {
        Integer rows = jdbc.queryForObject(
                "SELECT count(*) FROM forum.board_follow WHERE board_id = ? AND user_id = ?",
                Integer.class, BOARD_ID, USER_ID);
        return rows == null ? 0 : rows;
    }

    private void seedBoard(long id, String slug, String status) {
        jdbc.update("""
                INSERT INTO forum.board (id, slug, name, sort, status)
                VALUES (?, ?, ?, 0, ?)
                """, id, slug, slug, status);
    }

    private void cleanup() {
        jdbc.update("DELETE FROM forum.board_follow WHERE board_id IN (?, ?)", BOARD_ID, HIDDEN_BOARD_ID);
        jdbc.update("DELETE FROM forum.board WHERE id IN (?, ?)", BOARD_ID, HIDDEN_BOARD_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", USER_ID);
    }
}
