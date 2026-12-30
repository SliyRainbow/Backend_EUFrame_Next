package com.eypasoft.euframe.engagement.interaction.adapter.out.persistence;

import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort.CommentRecord;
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
 * 验证评论列表在按查看者隐藏被拉黑用户时：
 * 1) 最新 / 热门游标分页稳定，不漏条不重条；
 * 2) 楼中楼预览、总数与子分页同样隐藏被拉黑用户；
 * 3) 历史评论行不被删除，对未拉黑查看者或工作人员仍然可见。
 */
class JdbcInteractionBlockIntegrationTest {
    private static final long ARTICLE_ID = 9_401_001L;
    private static final long VIEWER = 9_401_101L;
    private static final long BLOCKED = 9_401_102L;
    private static final long OTHER = 9_401_103L;

    private JdbcTemplate jdbc;
    private JdbcInteractionPersistenceAdapter persistence;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        persistence = new JdbcInteractionPersistenceAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        seedUser(VIEWER);
        seedUser(BLOCKED);
        seedUser(OTHER);
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, body_html, published_at
                ) VALUES (?, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'Comment block paging', '', CURRENT_TIMESTAMP)
                """, ARTICLE_ID, OTHER);
        jdbc.update("INSERT INTO content.literature_article (article_id) VALUES (?)", ARTICLE_ID);
        jdbc.update("INSERT INTO content.article_stat (article_id) VALUES (?)", ARTICLE_ID);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void hidesBlockedAuthorsWithStableCursorPaginationForLatestAndHotAndPreservesHistoricalComments() {
        var c1 = persistence.createComment(ARTICLE_ID, OTHER, null, null, "C1", "<p>C1</p>", List.of());
        var c2 = persistence.createComment(ARTICLE_ID, BLOCKED, null, null, "C2-blocked", "<p>C2</p>", List.of());
        var c3 = persistence.createComment(ARTICLE_ID, VIEWER, null, null, "C3", "<p>C3</p>", List.of());
        var c4 = persistence.createComment(ARTICLE_ID, BLOCKED, null, null, "C4-blocked", "<p>C4</p>", List.of());
        var c5 = persistence.createComment(ARTICLE_ID, OTHER, null, null, "C5", "<p>C5</p>", List.of());

        // Set likes for HOT ordering: c4(10, blocked), c1(8), c2(6, blocked), c5(4), c3(2)
        jdbc.update("UPDATE interaction.comment SET like_count = 8 WHERE id = ?", c1.id());
        jdbc.update("UPDATE interaction.comment SET like_count = 6 WHERE id = ?", c2.id());
        jdbc.update("UPDATE interaction.comment SET like_count = 2 WHERE id = ?", c3.id());
        jdbc.update("UPDATE interaction.comment SET like_count = 10 WHERE id = ?", c4.id());
        jdbc.update("UPDATE interaction.comment SET like_count = 4 WHERE id = ?", c5.id());

        // LATEST sort with page size 2: expected [c5, c3] then [c1]
        List<Long> latestIds = paginateAll(false, 2, Set.of(BLOCKED));
        assertThat(latestIds).containsExactly(c5.id(), c3.id(), c1.id());

        // HOT sort with page size 2: expected [c1, c5] then [c3]
        List<Long> hotIds = paginateAll(true, 2, Set.of(BLOCKED));
        assertThat(hotIds).containsExactly(c1.id(), c5.id(), c3.id());

        // Historical comments remain intact for staff / unblocked viewers
        List<Long> allIds = paginateAll(false, 2, Set.of());
        assertThat(allIds).containsExactly(c5.id(), c4.id(), c3.id(), c2.id(), c1.id());
        assertThat(persistence.findThreadContaining(ARTICLE_ID, c2.id(), VIEWER, Set.of(BLOCKED))).isEmpty();
        assertThat(persistence.findThreadContaining(ARTICLE_ID, c2.id(), VIEWER, Set.of())).isPresent();
    }

    @Test
    void hidesBlockedChildRepliesInPreviewCountsAndChildPagination() {
        var root = persistence.createComment(ARTICLE_ID, OTHER, null, null, "Root", "<p>Root</p>", List.of());
        var r1 = persistence.createComment(ARTICLE_ID, OTHER, root.id(), OTHER, "R1", "<p>R1</p>", List.of());
        persistence.createComment(ARTICLE_ID, BLOCKED, root.id(), OTHER, "R2-blocked", "<p>R2</p>", List.of());
        var r3 = persistence.createComment(ARTICLE_ID, VIEWER, root.id(), OTHER, "R3", "<p>R3</p>", List.of());
        persistence.createComment(ARTICLE_ID, BLOCKED, root.id(), OTHER, "R4-blocked", "<p>R4</p>", List.of());
        var r5 = persistence.createComment(ARTICLE_ID, OTHER, root.id(), OTHER, "R5", "<p>R5</p>", List.of());

        var rootSlice = persistence.findComments(ARTICLE_ID, VIEWER, null, 10, false, Set.of(BLOCKED));
        assertThat(rootSlice.roots()).hasSize(1);
        CommentRecord loadedRoot = rootSlice.roots().getFirst();
        assertThat(loadedRoot.childCount()).isEqualTo(3L);
        assertThat(loadedRoot.children()).extracting(CommentRecord::id)
                .containsExactly(r1.id(), r3.id(), r5.id());

        // Child pagination with size 2: [r1, r3] then [r5]
        var page1 = persistence.findChildren(ARTICLE_ID, root.id(), VIEWER, null, 2, Set.of(BLOCKED));
        assertThat(page1.roots()).extracting(CommentRecord::id).containsExactly(r1.id(), r3.id());
        assertThat(page1.hasMore()).isTrue();
        var page2 = persistence.findChildren(ARTICLE_ID, root.id(), VIEWER, page1.nextCursor(), 2, Set.of(BLOCKED));
        assertThat(page2.roots()).extracting(CommentRecord::id).containsExactly(r5.id());
        assertThat(page2.hasMore()).isFalse();

        // Unfiltered view still has all 5 children
        var unfilteredRoot = persistence.findComments(ARTICLE_ID, VIEWER, null, 10, false, Set.of()).roots().getFirst();
        assertThat(unfilteredRoot.childCount()).isEqualTo(5L);
    }

    private List<Long> paginateAll(boolean hot, int pageSize, Set<Long> excluded) {
        List<Long> ids = new ArrayList<>();
        Long cursor = null;
        int guard = 0;
        while (guard++ < 10) {
            var slice = persistence.findComments(ARTICLE_ID, VIEWER, cursor, pageSize, hot, excluded);
            slice.roots().forEach(c -> ids.add(c.id()));
            if (!slice.hasMore()) {
                assertThat(slice.nextCursor()).isNull();
                break;
            }
            assertThat(slice.roots()).hasSize(pageSize);
            cursor = slice.nextCursor();
        }
        return ids;
    }

    private void seedUser(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, email, password, role, status, created_at, updated_at, version, token_version
                ) VALUES (?, ?, ?, 'hash', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "cblk-" + id, "cblk-" + id + "@test.local");
    }

    private void cleanup() {
        jdbc.update("DELETE FROM interaction.comment_reaction WHERE comment_id IN (SELECT id FROM interaction.comment WHERE article_id = ?)", ARTICLE_ID);
        jdbc.update("DELETE FROM interaction.comment WHERE article_id = ?", ARTICLE_ID);
        jdbc.update("DELETE FROM content.article_stat WHERE article_id = ?", ARTICLE_ID);
        jdbc.update("DELETE FROM content.literature_article WHERE article_id = ?", ARTICLE_ID);
        jdbc.update("DELETE FROM content.article WHERE id = ?", ARTICLE_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?, ?)", VIEWER, BLOCKED, OTHER);
    }
}
