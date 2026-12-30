package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.application.port.in.ForumReplyUseCase.ReplySort;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort.ReplyRecord;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证论坛回复列表按查看者隐藏被拉黑用户时：
 * 1) OLDEST / NEWEST / HOT 游标分页稳定，不漏楼不重楼；
 * 2) 楼中楼预览、总数、子分页与精彩回复同样隐藏被拉黑用户；
 * 3) 历史回复不被删除，对未拉黑查看者或工作人员仍然可见。
 */
class JdbcForumReplyBlockIntegrationTest {
    private static final long BOARD = 9_831_001L;
    private static final long VIEWER = 9_831_101L;
    private static final long BLOCKED = 9_831_102L;
    private static final long OTHER = 9_831_103L;

    private JdbcTemplate jdbc;
    private JdbcForumReplyAdapter replies;
    private long topicId;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        replies = new JdbcForumReplyAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        for (long user : List.of(VIEWER, BLOCKED, OTHER)) seedUser(user);
        jdbc.update("""
                INSERT INTO forum.board (id, slug, name, sort, status)
                VALUES (?, 'block-probe', '拉黑测试版块', 0, 'ACTIVE')
                """, BOARD);
        topicId = jdbc.queryForObject("""
                INSERT INTO forum.topic (board_id, author_id, title, content_html, status, published_at)
                VALUES (?, ?, 'Block test topic', '<p>body</p>', 'PUBLISHED', now())
                RETURNING id
                """, Long.class, BOARD, OTHER);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void hidesBlockedAuthorsWithStableCursorPaginationAcrossSortsAndPreservesHistoricalReplies() {
        long f1 = replies.insertFloor(topicId, OTHER, "<p>F1</p>").orElseThrow().id();
        long f2 = replies.insertFloor(topicId, BLOCKED, "<p>F2-blocked</p>").orElseThrow().id();
        long f3 = replies.insertFloor(topicId, VIEWER, "<p>F3</p>").orElseThrow().id();
        long f4 = replies.insertFloor(topicId, BLOCKED, "<p>F4-blocked</p>").orElseThrow().id();
        long f5 = replies.insertFloor(topicId, OTHER, "<p>F5</p>").orElseThrow().id();

        // Set reaction_count for HOT ordering: f4(10, blocked), f3(8), f2(6, blocked), f1(4), f5(2)
        jdbc.update("UPDATE forum.reply SET reaction_count = 4 WHERE id = ?", f1);
        jdbc.update("UPDATE forum.reply SET reaction_count = 6, highlighted = true WHERE id = ?", f2);
        jdbc.update("UPDATE forum.reply SET reaction_count = 8, highlighted = true WHERE id = ?", f3);
        jdbc.update("UPDATE forum.reply SET reaction_count = 10 WHERE id = ?", f4);
        jdbc.update("UPDATE forum.reply SET reaction_count = 2 WHERE id = ?", f5);

        assertThat(paginateFloors(ReplySort.OLDEST, 2, Set.of(BLOCKED))).containsExactly(f1, f3, f5);
        assertThat(paginateFloors(ReplySort.NEWEST, 2, Set.of(BLOCKED))).containsExactly(f5, f3, f1);
        assertThat(paginateFloors(ReplySort.HOT, 2, Set.of(BLOCKED))).containsExactly(f3, f1, f5);

        // Highlighted replies also hide blocked authors
        assertThat(replies.listHighlighted(topicId, 3, Set.of(BLOCKED)))
                .extracting(ReplyRecord::id)
                .containsExactly(f3);

        // Unfiltered (staff / unblocked viewer) sees all historical replies intact
        assertThat(paginateFloors(ReplySort.OLDEST, 2, Set.of())).containsExactly(f1, f2, f3, f4, f5);
        assertThat(replies.listHighlighted(topicId, 3, Set.of()))
                .extracting(ReplyRecord::id)
                .containsExactly(f2, f3);
    }

    @Test
    void hidesBlockedChildRepliesInPreviewCountsAndChildPagination() {
        long floor = replies.insertFloor(topicId, OTHER, "<p>Floor</p>").orElseThrow().id();
        long c1 = replies.insertChild(topicId, floor, OTHER, OTHER, "<p>C1</p>").orElseThrow().id();
        replies.insertChild(topicId, floor, BLOCKED, OTHER, "<p>C2-blocked</p>").orElseThrow();
        long c3 = replies.insertChild(topicId, floor, VIEWER, OTHER, "<p>C3</p>").orElseThrow().id();
        replies.insertChild(topicId, floor, BLOCKED, OTHER, "<p>C4-blocked</p>").orElseThrow();
        long c5 = replies.insertChild(topicId, floor, OTHER, OTHER, "<p>C5</p>").orElseThrow().id();

        assertThat(replies.listChildren(List.of(floor), 3, Set.of(BLOCKED)))
                .extracting(ReplyRecord::id)
                .containsExactly(c1, c3, c5);
        assertThat(replies.countChildren(List.of(floor), Set.of(BLOCKED)).get(floor)).isEqualTo(3L);
        assertThat(replies.countChildren(List.of(floor), Set.of()).get(floor)).isEqualTo(5L);

        // Child pagination size 2: [c1, c3] then [c5]
        List<ReplyRecord> p1Rows = replies.listChildrenPage(floor, null, 3, Set.of(BLOCKED));
        assertThat(p1Rows).hasSize(3);
        List<ReplyRecord> p1 = p1Rows.subList(0, 2);
        assertThat(p1).extracting(ReplyRecord::id).containsExactly(c1, c3);

        List<ReplyRecord> p2Rows = replies.listChildrenPage(floor, p1.getLast().id(), 3, Set.of(BLOCKED));
        assertThat(p2Rows).extracting(ReplyRecord::id).containsExactly(c5);
    }

    private List<Long> paginateFloors(ReplySort sort, int pageSize, Set<Long> excluded) {
        List<Long> ids = new ArrayList<>();
        Long cursor = null;
        int guard = 0;
        while (guard++ < 10) {
            List<ReplyRecord> fetched = replies.listFloors(topicId, cursor, pageSize + 1, sort, null, excluded);
            boolean hasMore = fetched.size() > pageSize;
            List<ReplyRecord> page = hasMore ? fetched.subList(0, pageSize) : fetched;
            page.forEach(r -> ids.add(r.id()));
            if (!hasMore) break;
            cursor = page.getLast().id();
        }
        return ids;
    }

    private void seedUser(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, email, password, role, status, created_at, updated_at, version, token_version
                ) VALUES (?, ?, ?, 'hash', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "fblk-" + id, "fblk-" + id + "@test.local");
    }

    private void cleanup() {
        jdbc.update("DELETE FROM forum.reply WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id = ?)", BOARD);
        jdbc.update("DELETE FROM forum.topic WHERE board_id = ?", BOARD);
        jdbc.update("DELETE FROM forum.board WHERE id = ?", BOARD);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?, ?)", VIEWER, BLOCKED, OTHER);
    }
}
