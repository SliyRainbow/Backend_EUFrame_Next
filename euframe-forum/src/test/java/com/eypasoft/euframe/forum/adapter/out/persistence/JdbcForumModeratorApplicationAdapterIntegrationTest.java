package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 版主申请计数适配器的真库测试：验证 count(status) 不受 list 200 行上限截断且按状态准确过滤。
 */
class JdbcForumModeratorApplicationAdapterIntegrationTest {
    private static final long BOARD_ID = 9_501_201L;
    private static final long FIRST_USER_ID = 9_501_300L;
    private static final int PENDING_ROWS = 205;
    private static final int APPROVED_ROWS = 3;
    private static final int REJECTED_ROWS = 2;

    private JdbcTemplate jdbc;
    private JdbcForumModeratorApplicationAdapter adapter;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        adapter = new JdbcForumModeratorApplicationAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        jdbc.update("""
                INSERT INTO forum.board(id, slug, name)
                VALUES (?, 'mod-app-count-probe', 'Mod App Count Probe')
                """, BOARD_ID);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void countsUncappedPendingApplicationsAboveTwoHundredAndFiltersByStatus() {
        long baselinePending = adapter.count("PENDING");
        long baselineApproved = adapter.count("APPROVED");
        long baselineRejected = adapter.count("REJECTED");
        long baselineAll = adapter.count(null);

        jdbc.update("""
                INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at)
                SELECT ? + g, 'mod-app-user-' || (? + g), 'fixture', 'USER', 1, now(), now()
                FROM generate_series(1, ?) AS g
                ON CONFLICT (id) DO NOTHING
                """, FIRST_USER_ID, FIRST_USER_ID, PENDING_ROWS + APPROVED_ROWS + REJECTED_ROWS);

        jdbc.update("""
                INSERT INTO forum.moderator_application(board_id, user_id, reason, status)
                SELECT ?, ? + g, 'pending reason', 'PENDING'
                FROM generate_series(1, ?) AS g
                """, BOARD_ID, FIRST_USER_ID, PENDING_ROWS);

        jdbc.update("""
                INSERT INTO forum.moderator_application(board_id, user_id, reason, status)
                SELECT ?, ? + ? + g, 'approved reason', 'APPROVED'
                FROM generate_series(1, ?) AS g
                """, BOARD_ID, FIRST_USER_ID, PENDING_ROWS, APPROVED_ROWS);

        jdbc.update("""
                INSERT INTO forum.moderator_application(board_id, user_id, reason, status)
                SELECT ?, ? + ? + ? + g, 'rejected reason', 'REJECTED'
                FROM generate_series(1, ?) AS g
                """, BOARD_ID, FIRST_USER_ID, PENDING_ROWS, APPROVED_ROWS, REJECTED_ROWS);

        assertThat(adapter.list("PENDING", 200)).hasSize(200);
        assertThat(adapter.count("PENDING")).isEqualTo(baselinePending + PENDING_ROWS);
        assertThat(adapter.count("APPROVED")).isEqualTo(baselineApproved + APPROVED_ROWS);
        assertThat(adapter.count("REJECTED")).isEqualTo(baselineRejected + REJECTED_ROWS);
        assertThat(adapter.count(null))
                .isEqualTo(baselineAll + PENDING_ROWS + APPROVED_ROWS + REJECTED_ROWS);
    }

    private void cleanup() {
        jdbc.update("DELETE FROM forum.moderator_application WHERE board_id = ?", BOARD_ID);
        jdbc.update("DELETE FROM forum.board WHERE id = ?", BOARD_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id BETWEEN ? AND ?",
                FIRST_USER_ID + 1, FIRST_USER_ID + PENDING_ROWS + APPROVED_ROWS + REJECTED_ROWS);
    }
}
