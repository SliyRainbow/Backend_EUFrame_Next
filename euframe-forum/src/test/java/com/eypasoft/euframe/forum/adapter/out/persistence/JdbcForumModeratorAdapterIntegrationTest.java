package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.application.port.out.ForumModeratorPersistencePort.ModeratorRow;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 版主授权表的真库行为：ON CONFLICT 幂等、按用户反查、版块删除级联。
 * 幂等与级联都由约束保证，只有真库能验。
 */
class JdbcForumModeratorAdapterIntegrationTest {
    private static final long BOARD_ID = 9_500_201L;
    private static final long OTHER_BOARD_ID = 9_500_202L;
    private static final long USER_ID = 9_500_301L;
    private static final long ADMIN_ID = 9_500_302L;

    private JdbcTemplate jdbc;
    private JdbcForumModeratorAdapter adapter;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        adapter = new JdbcForumModeratorAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        seedUser(USER_ID, "moderator-");
        seedUser(ADMIN_ID, "moderator-admin-");
        seedBoard(BOARD_ID, "moderator-probe");
        seedBoard(OTHER_BOARD_ID, "moderator-probe-2");
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void grantIsIdempotent() {
        assertTrue(adapter.grant(BOARD_ID, USER_ID, ADMIN_ID));
        // 第二次任命不该报错，也不该翻倍
        assertFalse(adapter.grant(BOARD_ID, USER_ID, ADMIN_ID));
        assertEquals(1, adapter.listByBoard(BOARD_ID).size());
    }

    @Test
    void revokeReportsWhetherAnythingWasRemoved() {
        adapter.grant(BOARD_ID, USER_ID, ADMIN_ID);
        assertTrue(adapter.revoke(BOARD_ID, USER_ID));
        assertFalse(adapter.revoke(BOARD_ID, USER_ID));
        assertFalse(adapter.isModerator(BOARD_ID, USER_ID));
    }

    @Test
    void authorityIsScopedToTheGrantedBoard() {
        adapter.grant(BOARD_ID, USER_ID, ADMIN_ID);

        assertTrue(adapter.isModerator(BOARD_ID, USER_ID));
        assertFalse(adapter.isModerator(OTHER_BOARD_ID, USER_ID));
        assertFalse(adapter.isModerator(BOARD_ID, ADMIN_ID));
    }

    @Test
    void boardIdsOfListsEveryGrant() {
        adapter.grant(BOARD_ID, USER_ID, ADMIN_ID);
        adapter.grant(OTHER_BOARD_ID, USER_ID, ADMIN_ID);

        assertEquals(List.of(BOARD_ID, OTHER_BOARD_ID),
                adapter.boardIdsOf(USER_ID).stream().sorted().toList());
        assertEquals(List.of(), adapter.boardIdsOf(ADMIN_ID));
    }

    @Test
    void rowsCarryGrantMetadata() {
        adapter.grant(BOARD_ID, USER_ID, ADMIN_ID);

        ModeratorRow row = adapter.listByBoard(BOARD_ID).get(0);
        assertEquals(BOARD_ID, row.boardId());
        assertEquals(USER_ID, row.userId());
        assertEquals(ADMIN_ID, row.grantedBy());
        assertTrue(row.grantedAt() != null);
    }

    /** 版块被物理删除时，悬空的授权不该留下来。 */
    @Test
    void deletingBoardCascadesGrants() {
        adapter.grant(BOARD_ID, USER_ID, ADMIN_ID);
        jdbc.update("DELETE FROM forum.board WHERE id = ?", BOARD_ID);

        assertEquals(List.of(), adapter.boardIdsOf(USER_ID));
    }

    private void seedUser(long id, String prefix) {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'integration-test', 'USER', 1,
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, prefix + id);
    }

    private void seedBoard(long id, String slug) {
        jdbc.update("""
                INSERT INTO forum.board (id, slug, name, sort, status)
                VALUES (?, ?, ?, 0, 'ACTIVE')
                """, id, slug, slug);
    }

    private void cleanup() {
        jdbc.update("DELETE FROM forum.board_moderator WHERE board_id IN (?, ?)", BOARD_ID, OTHER_BOARD_ID);
        jdbc.update("DELETE FROM forum.board WHERE id IN (?, ?)", BOARD_ID, OTHER_BOARD_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", USER_ID, ADMIN_ID);
    }
}
