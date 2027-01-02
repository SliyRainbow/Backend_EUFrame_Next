package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.application.port.in.ForumReplyUseCase.ReplySort;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort.ReplyRecord;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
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

    private DataSource dataSource;
    private JdbcTemplate jdbc;
    private JdbcForumReplyAdapter replies;
    private long topicId;

    @BeforeEach
    void setUp() {
        dataSource = PostgresIntegrationDatabase.dataSource();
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

    @Test
    void listsTopThreeChildrenPerFloorAndDeduplicatesParentReplyIds() {
        long f1 = replies.insertFloor(topicId, OTHER, "<p>F1</p>").orElseThrow().id();
        long f2 = replies.insertFloor(topicId, OTHER, "<p>F2</p>").orElseThrow().id();
        long f3 = replies.insertFloor(topicId, OTHER, "<p>F3</p>").orElseThrow().id();

        long f1c1 = replies.insertChild(topicId, f1, OTHER, OTHER, "<p>F1-C1</p>").orElseThrow().id();
        long f1c2 = replies.insertChild(topicId, f1, VIEWER, OTHER, "<p>F1-C2</p>").orElseThrow().id();
        long f1c3 = replies.insertChild(topicId, f1, OTHER, OTHER, "<p>F1-C3</p>").orElseThrow().id();
        long f1c4 = replies.insertChild(topicId, f1, OTHER, OTHER, "<p>F1-C4</p>").orElseThrow().id();
        long f1cDeleted = replies.insertChild(topicId, f1, OTHER, OTHER, "<p>F1-C-del</p>").orElseThrow().id();
        jdbc.update("UPDATE forum.reply SET status = 'DELETED' WHERE id = ?", f1cDeleted);

        long f2c1 = replies.insertChild(topicId, f2, OTHER, OTHER, "<p>F2-C1</p>").orElseThrow().id();
        long f2c2 = replies.insertChild(topicId, f2, VIEWER, OTHER, "<p>F2-C2</p>").orElseThrow().id();

        List<ReplyRecord> previews = replies.listChildren(List.of(f2, f1, f2, f3, f1), 3, Set.of());
        assertThat(previews)
                .extracting(ReplyRecord::id)
                .containsExactly(f1c1, f1c2, f1c3, f2c1, f2c2);

        List<ReplyRecord> unlimited = replies.listChildren(List.of(f1, f2, f3), 0, Set.of());
        assertThat(unlimited)
                .extracting(ReplyRecord::id)
                .containsExactly(f1c1, f1c2, f1c3, f1c4, f2c1, f2c2);
    }

    @Test
    void usesCoveringAndHotIndexesInExplainAnalyzePlans() {
        // Seed 120 floors with 60 interleaved children each (7,200 child rows) so parent_reply_id
        // selectivity (<1%) reflects a multi-floor table rather than a tiny 20-parent table where
        // PostgreSQL's LIMIT-3 cost model can prefer scanning reply_pkey when correlation dips.
        List<Long> floorIds = jdbc.queryForList("""
                INSERT INTO forum.reply (topic_id, author_id, floor_no, reaction_count, content_html, status)
                SELECT ?, ?, g, (g * 7) % 13, '<p>Floor ' || g || '</p>', 'PUBLISHED'
                  FROM generate_series(1, 120) AS g
                RETURNING id
                """, Long.class, topicId, OTHER);
        jdbc.update("""
                INSERT INTO forum.reply (topic_id, author_id, parent_reply_id, reply_to_user_id, content_html, status)
                SELECT ?, ?, p.id, ?, '<p>child-' || g.n || '</p>', 'PUBLISHED'
                  FROM generate_series(1, 60) AS g(n)
                 CROSS JOIN forum.reply p
                 WHERE p.topic_id = ? AND p.parent_reply_id IS NULL
                 ORDER BY g.n, p.id
                """, topicId, OTHER, OTHER, topicId);
        // Seed non-published root floors (HIDDEN / DELETED) alongside published floors and nested children
        // to confirm root-floor pagination skips them at the index level without heap-fetch filtering.
        jdbc.update("""
                INSERT INTO forum.reply (topic_id, author_id, floor_no, reaction_count, content_html, status)
                SELECT ?, ?, 120 + g, 0, '<p>Unpublished floor ' || g || '</p>',
                       CASE WHEN g % 2 = 0 THEN 'DELETED' ELSE 'HIDDEN' END
                  FROM generate_series(1, 40) AS g
                """, topicId, OTHER);
        jdbc.execute("VACUUM ANALYZE forum.reply");

        List<Long> pageFloorIds = floorIds.subList(0, 20);
        CapturingNamedJdbc capturingJdbc = new CapturingNamedJdbc(dataSource);
        JdbcForumReplyAdapter probed = new JdbcForumReplyAdapter(capturingJdbc);

        List<ReplyRecord> previews = probed.listChildren(pageFloorIds, 3);
        assertThat(previews).hasSize(60);
        String listChildrenPlan = capturingJdbc.explainLast();
        assertThat(listChildrenPlan)
                .as("listChildren EXPLAIN plan:\n%s", listChildrenPlan)
                .contains("Nested Loop")
                .contains("Index Scan using idx_forum_reply_parent_published")
                .contains("Index Cond: (parent_reply_id = p.parent_id)")
                .doesNotContain("reply_pkey")
                .doesNotContain("WindowAgg");

        List<ReplyRecord> childPage = probed.listChildrenPage(pageFloorIds.getFirst(), null, 11);
        assertThat(childPage).hasSize(11);
        String listChildrenPagePlan = capturingJdbc.explainLast();
        assertThat(listChildrenPagePlan)
                .as("listChildrenPage EXPLAIN plan:\n%s", listChildrenPagePlan)
                .contains("Index Scan using idx_forum_reply_parent_published")
                .doesNotContain("reply_pkey")
                .doesNotContain("Sort");

        Map<Long, Long> counts = probed.countChildren(pageFloorIds);
        assertThat(counts).hasSize(20);
        assertThat(counts.values()).containsOnly(60L);
        String countChildrenPlan = capturingJdbc.explainLast();
        assertThat(countChildrenPlan)
                .as("countChildren EXPLAIN plan:\n%s", countChildrenPlan)
                .contains("Index Only Scan")
                .contains("idx_forum_reply_parent_published");

        List<ReplyRecord> oldestFloors = probed.listFloors(topicId, null, 21, ReplySort.OLDEST, null);
        assertThat(oldestFloors).hasSize(21);
        assertThat(oldestFloors).isSortedAccordingTo(Comparator.comparingLong(ReplyRecord::id));
        String oldestFloorsPlan = capturingJdbc.explainLast();
        assertThat(oldestFloorsPlan)
                .as("listFloors(OLDEST) EXPLAIN plan:\n%s", oldestFloorsPlan)
                .contains("Index Scan using idx_forum_reply_topic_root_id")
                .doesNotContain("Sort");
        assertThat(replyScanSection(oldestFloorsPlan))
                .as("listFloors(OLDEST) reply scan node should not heap-filter child/unpublished rows:\n%s",
                        oldestFloorsPlan)
                .doesNotContain("Filter:")
                .doesNotContain("Rows Removed by Filter");

        List<ReplyRecord> oldestNextPage = probed.listFloors(
                topicId, oldestFloors.getLast().id(), 21, ReplySort.OLDEST, null);
        assertThat(oldestNextPage).hasSize(21);
        assertThat(oldestNextPage).isSortedAccordingTo(Comparator.comparingLong(ReplyRecord::id));
        String oldestNextPlan = capturingJdbc.explainLast();
        assertThat(oldestNextPlan)
                .as("listFloors(OLDEST, cursor) EXPLAIN plan:\n%s", oldestNextPlan)
                .contains("Index Scan using idx_forum_reply_topic_root_id")
                .doesNotContain("Sort");
        assertThat(replyScanSection(oldestNextPlan))
                .as("listFloors(OLDEST, cursor) reply scan node should not heap-filter child/unpublished rows:\n%s",
                        oldestNextPlan)
                .doesNotContain("Filter:")
                .doesNotContain("Rows Removed by Filter");

        List<ReplyRecord> newestFloors = probed.listFloors(topicId, null, 21, ReplySort.NEWEST, null);
        assertThat(newestFloors).hasSize(21);
        assertThat(newestFloors).isSortedAccordingTo(Comparator.comparingLong(ReplyRecord::id).reversed());
        String newestFloorsPlan = capturingJdbc.explainLast();
        assertThat(newestFloorsPlan)
                .as("listFloors(NEWEST) EXPLAIN plan:\n%s", newestFloorsPlan)
                .contains("Index Scan Backward using idx_forum_reply_topic_root_id")
                .doesNotContain("Sort");
        assertThat(replyScanSection(newestFloorsPlan))
                .as("listFloors(NEWEST) reply scan node should not heap-filter child/unpublished rows:\n%s",
                        newestFloorsPlan)
                .doesNotContain("Filter:")
                .doesNotContain("Rows Removed by Filter");

        List<ReplyRecord> newestNextPage = probed.listFloors(
                topicId, newestFloors.getLast().id(), 21, ReplySort.NEWEST, null);
        assertThat(newestNextPage).hasSize(21);
        assertThat(newestNextPage).isSortedAccordingTo(Comparator.comparingLong(ReplyRecord::id).reversed());
        String newestNextPlan = capturingJdbc.explainLast();
        assertThat(newestNextPlan)
                .as("listFloors(NEWEST, cursor) EXPLAIN plan:\n%s", newestNextPlan)
                .contains("Index Scan Backward using idx_forum_reply_topic_root_id")
                .doesNotContain("Sort");
        assertThat(replyScanSection(newestNextPlan))
                .as("listFloors(NEWEST, cursor) reply scan node should not heap-filter child/unpublished rows:\n%s",
                        newestNextPlan)
                .doesNotContain("Filter:")
                .doesNotContain("Rows Removed by Filter");

        List<ReplyRecord> hotFloors = probed.listFloors(topicId, null, 21, ReplySort.HOT, null);
        assertThat(hotFloors).hasSize(21);
        assertThat(hotFloors).isSortedAccordingTo(
                Comparator.comparingLong(ReplyRecord::reactionCount).reversed()
                        .thenComparing(Comparator.comparingLong(ReplyRecord::id).reversed()));
        String hotFloorsPlan = capturingJdbc.explainLast();
        assertThat(hotFloorsPlan)
                .as("listFloors(HOT) EXPLAIN plan:\n%s", hotFloorsPlan)
                .contains("idx_forum_reply_topic_hot")
                .doesNotContain("Sort");
    }

    private static String replyScanSection(String plan) {
        int subPlanIndex = plan.indexOf("SubPlan ");
        return subPlanIndex >= 0 ? plan.substring(0, subPlanIndex) : plan;
    }

    private static final class CapturingNamedJdbc extends NamedParameterJdbcTemplate {
        private String lastSql;
        private SqlParameterSource lastParams;

        private CapturingNamedJdbc(DataSource dataSource) {
            super(dataSource);
        }

        @Override
        public <T> List<T> query(String sql, SqlParameterSource paramSource, RowMapper<T> rowMapper) {
            this.lastSql = sql;
            this.lastParams = paramSource;
            return super.query(sql, paramSource, rowMapper);
        }

        @Override
        public void query(String sql, SqlParameterSource paramSource, RowCallbackHandler rch) {
            this.lastSql = sql;
            this.lastParams = paramSource;
            super.query(sql, paramSource, rch);
        }

        private String explainLast() {
            List<String> lines = super.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + lastSql, lastParams, String.class);
            return String.join("\n", lines);
        }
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
