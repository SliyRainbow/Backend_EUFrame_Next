package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 审计流水的真库约束：target_type 有 CHECK 且列宽有限，action 也有长度上限。
 *
 * 这一层只能真库测，而且必须测：加一类处置目标（V28 的版块分类）时忘了放宽约束，
 * 写审计会抛 PSQLException → 全局处理器转成 409，整个事务回滚，
 * 管理端看到的是"创建失败"，而单测里 audit 是个 mock，完全照单全收。
 */
class JdbcForumModerationAuditAdapterIntegrationTest {
    private static final long OPERATOR_ID = 9_500_401L;
    private static final long TARGET_ID = 9_500_402L;

    private JdbcTemplate jdbc;
    private JdbcForumModerationAuditAdapter adapter;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        adapter = new JdbcForumModerationAuditAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    /** 每一类处置目标都要真的写得进去——包括 V28 之后才有的 CATEGORY。 */
    @ParameterizedTest
    @ValueSource(strings = { "TOPIC", "REPLY", "BOARD", "CATEGORY" })
    void acceptsEveryDeclaredTargetType(String targetType) {
        adapter.append(targetType, TARGET_ID, OPERATOR_ID, "CREATE", "probe");

        assertEquals(1, count(targetType));
    }

    /** 本批新增的动作名都比原来长（ACCEPT_ANSWER / REVOKE_MODERATOR），列宽必须放得下。 */
    @ParameterizedTest
    @ValueSource(strings = { "GRANT_MODERATOR", "REVOKE_MODERATOR", "MOVE_BOARD", "ACCEPT_ANSWER", "UNHIGHLIGHT" })
    void acceptsEveryDeclaredAction(String action) {
        adapter.append("TOPIC", TARGET_ID, OPERATOR_ID, action, "probe");

        assertEquals(1, count("TOPIC"));
    }

    @Test
    void pagesOnlyTheRequestedTopicsEventsNewestFirst() {
        adapter.append("TOPIC", TARGET_ID, OPERATOR_ID, "APPROVE", "");
        adapter.append("TOPIC", TARGET_ID, OPERATOR_ID, "REVISE", "note");
        adapter.append("REPLY", TARGET_ID, OPERATOR_ID, "DELETE", "");
        adapter.append("TOPIC", TARGET_ID + 1, OPERATOR_ID, "DELETE", "");
        assertEquals(2L, adapter.countTopicEvents(TARGET_ID));
        assertEquals("note", adapter.listTopicEvents(TARGET_ID, 0, 1).getFirst().detail());
        assertEquals("APPROVE", adapter.listTopicEvents(TARGET_ID, 1, 1).getFirst().action());
    }

    @Test
    void nullDetailIsStoredAsAnEmptyString() {
        adapter.append("TOPIC", TARGET_ID, OPERATOR_ID, "HIDE", null);

        assertEquals("", jdbc.queryForObject(
                "SELECT detail FROM forum.moderation_event WHERE target_id = ?", String.class, TARGET_ID));
    }

    /** CHECK 仍然守着门：拼错的目标类型该在写入时就炸，而不是留一条查不到的流水。 */
    @Test
    void rejectsAnUndeclaredTargetType() {
        assertThrows(Exception.class,
                () -> adapter.append("BOARD_CATEGORY", TARGET_ID, OPERATOR_ID, "CREATE", "probe"));
    }

    private Integer count(String targetType) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM forum.moderation_event WHERE target_type = ? AND target_id = ?",
                Integer.class, targetType, TARGET_ID);
    }

    private void cleanup() {
        jdbc.update("DELETE FROM forum.moderation_event WHERE target_id = ? OR operator_id = ?",
                TARGET_ID, OPERATOR_ID);
    }
}
