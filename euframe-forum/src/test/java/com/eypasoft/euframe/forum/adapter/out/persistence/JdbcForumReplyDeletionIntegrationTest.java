package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdbcForumReplyDeletionIntegrationTest {
    @Test
    void deletingFloorAndChildrenRestoresLatestRemainingReplyAndEmptyTopicTime() {
        var source = PostgresIntegrationDatabase.dataSource();
        var jdbc = new JdbcTemplate(source);
        var replies = new JdbcForumReplyAdapter(new NamedParameterJdbcTemplate(source));
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            jdbc.update("""
                    INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at)
                    VALUES(99111,'deletion-author','x','USER',1,now(),now()),
                          (99112,'deletion-replier','x','USER',1,now(),now())
                    """);
            long board = jdbc.queryForObject("INSERT INTO forum.board(slug,name,reply_count)"
                    + " VALUES('deletion-board','Board',4) RETURNING id", Long.class);
            long topic = jdbc.queryForObject("""
                    INSERT INTO forum.topic(board_id,author_id,title,content_html,status,published_at,reply_count,
                        last_reply_user_id,last_reply_at)
                    VALUES(?,99111,'Topic','Body','PUBLISHED','2026-01-01T00:00:00Z',4,99112,'2026-01-03T00:00:00Z') RETURNING id
                    """, Long.class, board);
            long first = insert(jdbc, topic, null, 99111, "2026-01-02T00:00:00Z");
            long latest = insert(jdbc, topic, null, 99112, "2026-01-03T00:00:00Z");
            insert(jdbc, topic, latest, 99112, "2026-01-03T00:00:00Z");
            insert(jdbc, topic, latest, 99111, "2026-01-03T00:00:00Z");

            assertThat(replies.softDeleteWithChildren(latest)).contains(3);
            assertThat(jdbc.queryForObject("SELECT reply_count FROM forum.topic WHERE id=?", Long.class, topic)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT reply_count FROM forum.board WHERE id=?", Long.class, board)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT last_reply_user_id FROM forum.topic WHERE id=?", Long.class, topic)).isEqualTo(99111);
            assertThat(jdbc.queryForObject("SELECT last_reply_at FROM forum.topic WHERE id=?", Timestamp.class, topic).toInstant())
                    .isEqualTo(Instant.parse("2026-01-02T00:00:00Z"));
            assertThat(replies.softDeleteWithChildren(latest)).isEmpty();

            assertThat(replies.softDeleteWithChildren(first)).contains(1);
            assertThat(jdbc.queryForObject("SELECT last_reply_user_id FROM forum.topic WHERE id=?", Long.class, topic)).isNull();
            assertThat(jdbc.queryForObject("SELECT last_reply_at=published_at FROM forum.topic WHERE id=?", Boolean.class, topic)).isTrue();
            assertThat(jdbc.queryForObject("SELECT reply_count FROM forum.topic WHERE id=?", Long.class, topic)).isZero();
        });
    }

    @Test
    void adminReplyPatrolResolvesContextAcceptedFlagAndCascadedDeletionAudit() {
        var source = PostgresIntegrationDatabase.dataSource();
        var jdbc = new JdbcTemplate(source);
        var replies = new JdbcForumReplyAdapter(new NamedParameterJdbcTemplate(source));
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            jdbc.update("""
                    INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at)
                    VALUES(99211,'patrol-author','x','USER',1,now(),now()),
                          (99212,'patrol-replier','x','USER',1,now(),now()),
                          (99213,'patrol-editor','x','EDITOR',1,now(),now())
                    """);
            long board = jdbc.queryForObject("INSERT INTO forum.board(slug,name,reply_count)"
                    + " VALUES('patrol-board','巡检版块',2) RETURNING id", Long.class);
            long topic = jdbc.queryForObject("""
                    INSERT INTO forum.topic(board_id,author_id,title,content_html,status,published_at,reply_count)
                    VALUES(?,99211,'冬季巡检测试帖','Body','PUBLISHED','2026-02-01T00:00:00Z',2) RETURNING id
                    """, Long.class, board);
            long floor = insert(jdbc, topic, null, 99211, "2026-02-02T00:00:00Z");
            long child = insert(jdbc, topic, floor, 99212, "2026-02-03T00:00:00Z");
            jdbc.update("UPDATE forum.topic SET accepted_reply_id=? WHERE id=?", floor, topic);

            assertThat(replies.countForAdmin("PUBLISHED", topic, null, "巡检测试")).isEqualTo(2);
            var published = replies.pageForAdmin("PUBLISHED", topic, null, null, 0, 20);
            assertThat(published).hasSize(2);
            assertThat(published.get(0).id()).isEqualTo(child);
            assertThat(published.get(0).parentFloorNo()).isEqualTo(1);
            assertThat(published.get(1).id()).isEqualTo(floor);
            assertThat(published.get(1).accepted()).isTrue();
            assertThat(published.get(1).childCount()).isEqualTo(1);
            assertThat(replies.pageForAdmin("PUBLISHED", topic, 99212L, null, 0, 20)).containsExactly(published.getFirst());
            assertThat(replies.pageForAdmin("PUBLISHED", topic + 1, 99212L, null, 0, 20)).isEmpty();

            jdbc.update("UPDATE forum.topic SET accepted_reply_id=NULL WHERE id=?", topic);
            assertThat(replies.softDeleteWithChildren(floor)).contains(2);
            assertThat(replies.pageForAdmin("PUBLISHED", topic, null, null, 0, 20)).isEmpty();
            jdbc.update("""
                    INSERT INTO forum.moderation_event(target_type,target_id,operator_id,action,detail)
                    VALUES('REPLY',?,99213,'DELETE','违规灌水')
                    """, floor);

            var deleted = replies.pageForAdmin("DELETED", topic, null, null, 0, 20);
            assertThat(deleted).hasSize(2);
            assertThat(deleted).allSatisfy(row -> {
                assertThat(row.deletedBy()).isEqualTo(99213L);
                assertThat(row.deleteReason()).isEqualTo("违规灌水");
            });
        });
    }

    @Test
    void deletionSeesAConcurrentReplyAfterWaitingForItsTopicLock() throws Exception {
        var source = PostgresIntegrationDatabase.dataSource();
        var jdbc = new JdbcTemplate(source);
        var replies = new JdbcForumReplyAdapter(new NamedParameterJdbcTemplate(source));
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        jdbc.update("""
                INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at)
                VALUES(99113,'concurrent-author','x','USER',1,now(),now()),
                      (99114,'concurrent-replier','x','USER',1,now(),now())
                """);
        long board = jdbc.queryForObject("INSERT INTO forum.board(slug,name)"
                + " VALUES('concurrent-deletion-board','Board') RETURNING id", Long.class);
        try {
            long topic = jdbc.queryForObject("""
                    INSERT INTO forum.topic(board_id,author_id,title,content_html,status,published_at)
                    VALUES(?,99113,'Topic','Body','PUBLISHED',now()) RETURNING id
                    """, Long.class, board);
            long first = transaction.execute(status -> replies.insertFloor(topic, 99113, "First").orElseThrow().id());
            var inserted = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var deleting = new CountDownLatch(1);
            try (var executor = Executors.newFixedThreadPool(2)) {
                var insertion = executor.submit(() -> transaction.execute(status -> {
                    var reply = replies.insertFloor(topic, 99114, "Concurrent").orElseThrow();
                    inserted.countDown();
                    await(release);
                    return reply;
                }));
                try {
                    assertThat(inserted.await(10, TimeUnit.SECONDS)).isTrue();
                    var deletion = executor.submit(() -> transaction.execute(status -> {
                        jdbc.execute("SET LOCAL statement_timeout='10s'");
                        deleting.countDown();
                        return replies.softDeleteWithChildren(first);
                    }));
                    assertThat(deleting.await(10, TimeUnit.SECONDS)).isTrue();
                    assertThatThrownBy(() -> deletion.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                    release.countDown();
                    var concurrent = insertion.get(10, TimeUnit.SECONDS);
                    assertThat(deletion.get(10, TimeUnit.SECONDS)).contains(1);
                    assertThat(jdbc.queryForObject("SELECT last_reply_user_id FROM forum.topic WHERE id=?", Long.class, topic))
                            .isEqualTo(concurrent.authorId());
                    assertThat(jdbc.queryForObject("SELECT last_reply_at FROM forum.topic WHERE id=?", Timestamp.class, topic).toInstant())
                            .isEqualTo(concurrent.createdAt());
                    assertThat(jdbc.queryForObject("SELECT reply_count FROM forum.topic WHERE id=?", Long.class, topic)).isEqualTo(1);
                    assertThat(jdbc.queryForObject("SELECT reply_count FROM forum.board WHERE id=?", Long.class, board)).isEqualTo(1);
                } finally {
                    release.countDown();
                }
            }
        } finally {
            jdbc.update("DELETE FROM forum.reply WHERE topic_id IN (SELECT id FROM forum.topic WHERE board_id=?)", board);
            jdbc.update("DELETE FROM forum.topic WHERE board_id=?", board);
            jdbc.update("DELETE FROM forum.board WHERE id=?", board);
            jdbc.update("DELETE FROM identity.user_account WHERE id IN (99113,99114)");
        }
    }

    @Test
    void adminReplySearchFiltersHiddenLockedTopicsHtmlChildCountsAndDeleteAttribution() {
        var source = PostgresIntegrationDatabase.dataSource();
        var jdbc = new JdbcTemplate(source);
        var replies = new JdbcForumReplyAdapter(new NamedParameterJdbcTemplate(source));
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            assertThat(jdbc.queryForList("""
                    SELECT indexname FROM pg_indexes
                    WHERE schemaname = 'forum'
                      AND indexname IN (
                          'idx_forum_reply_content_html_trgm',
                          'idx_forum_topic_non_draft_title_trgm'
                      )
                    ORDER BY indexname
                    """, String.class))
                    .containsExactly(
                            "idx_forum_reply_content_html_trgm",
                            "idx_forum_topic_non_draft_title_trgm");

            jdbc.update("""
                    INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at)
                    VALUES(99221,'search-author','x','USER',1,now(),now()),
                          (99222,'search-replier','x','USER',1,now(),now()),
                          (99223,'mod-direct','x','EDITOR',1,now(),now()),
                          (99224,'mod-parent','x','EDITOR',1,now(),now())
                    """);
            long board = jdbc.queryForObject("INSERT INTO forum.board(slug,name,reply_count)"
                    + " VALUES('search-board','检索版块',6) RETURNING id", Long.class);
            long hiddenTopic = jdbc.queryForObject("""
                    INSERT INTO forum.topic(board_id,author_id,title,content_html,status,published_at,reply_count)
                    VALUES(?,99221,'AlphaHiddenTitle','Body','REJECTED','2026-03-01T00:00:00Z',3) RETURNING id
                    """, Long.class, board);
            long lockedTopic = jdbc.queryForObject("""
                    INSERT INTO forum.topic(board_id,author_id,title,content_html,status,locked,published_at,reply_count)
                    VALUES(?,99221,'BetaLockedTitle','Body','PENDING',true,'2026-03-01T00:00:00Z',2) RETURNING id
                    """, Long.class, board);
            long draftTopic = jdbc.queryForObject("""
                    INSERT INTO forum.topic(board_id,author_id,title,content_html,status,published_at,reply_count)
                    VALUES(?,99221,'AlphaHiddenTitle Draft','Body','DRAFT','2026-03-01T00:00:00Z',1) RETURNING id
                    """, Long.class, board);

            long hiddenFloor = insertWithContent(
                    jdbc, hiddenTopic, null, 99221, "<p>Plain hidden floor</p>", "2026-03-02T00:00:00Z");
            long hiddenChildPublished = insertWithContent(
                    jdbc, hiddenTopic, hiddenFloor, 99222, "<p>NeedleHtmlToken child</p>", "2026-03-02T01:00:00Z");
            long hiddenChildDeleted = insertWithContent(
                    jdbc, hiddenTopic, hiddenFloor, 99222, "<p>Deleted sibling</p>", "2026-03-02T02:00:00Z");
            jdbc.update("UPDATE forum.reply SET status='DELETED' WHERE id=?", hiddenChildDeleted);

            long lockedFloor = insertWithContent(
                    jdbc, lockedTopic, null, 99221, "<p>Locked floor body</p>", "2026-03-02T03:00:00Z");
            long lockedChild = insertWithContent(
                    jdbc, lockedTopic, lockedFloor, 99222, "<p>Another reply</p>", "2026-03-02T03:00:00Z");
            insertWithContent(
                    jdbc, draftTopic, null, 99221, "<p>NeedleHtmlToken in draft</p>", "2026-03-02T04:00:00Z");

            // Keyword on reply HTML (case-insensitive) excludes DRAFT topic replies
            assertThat(replies.countForAdmin("PUBLISHED", null, null, "needlehtmltoken")).isEqualTo(1);
            var htmlMatches = replies.pageForAdmin("PUBLISHED", null, null, "needlehtmltoken", 0, 20);
            assertThat(htmlMatches).hasSize(1);
            assertThat(htmlMatches.getFirst().id()).isEqualTo(hiddenChildPublished);
            assertThat(htmlMatches.getFirst().childCount()).isZero();

            // Keyword on HIDDEN topic title excludes DRAFT topic and computes PUBLISHED child_count only
            assertThat(replies.countForAdmin("PUBLISHED", null, null, "alphahiddentitle")).isEqualTo(2);
            var hiddenMatches = replies.pageForAdmin("PUBLISHED", null, null, "alphahiddentitle", 0, 20);
            assertThat(hiddenMatches).extracting(ForumReplyPersistencePort.AdminReplyRecord::id)
                    .containsExactly(hiddenChildPublished, hiddenFloor);
            assertThat(hiddenMatches.get(1).childCount()).isEqualTo(1);

            // Keyword on LOCKED topic title + pagination tie-breaking on identical created_at (id DESC)
            assertThat(replies.countForAdmin("PUBLISHED", null, null, "betalockedtitle")).isEqualTo(2);
            var lockedPage0 = replies.pageForAdmin("PUBLISHED", null, null, "betalockedtitle", 0, 1);
            var lockedPage1 = replies.pageForAdmin("PUBLISHED", null, null, "betalockedtitle", 1, 1);
            assertThat(lockedPage0).hasSize(1);
            assertThat(lockedPage0.getFirst().id()).isEqualTo(lockedChild);
            assertThat(lockedPage0.getFirst().childCount()).isZero();
            assertThat(lockedPage1).hasSize(1);
            assertThat(lockedPage1.getFirst().id()).isEqualTo(lockedFloor);
            assertThat(lockedPage1.getFirst().childCount()).isEqualTo(1);

            // Batched child_count across multiple floors and children in a single page
            var allPublished = replies.pageForAdmin("PUBLISHED", null, null, null, 0, 20);
            assertThat(allPublished)
                    .filteredOn(row -> row.id() == hiddenFloor || row.id() == lockedFloor)
                    .allSatisfy(row -> assertThat(row.childCount()).isEqualTo(1));
            assertThat(allPublished)
                    .filteredOn(row -> row.id() == hiddenChildPublished || row.id() == lockedChild)
                    .allSatisfy(row -> assertThat(row.childCount()).isZero());

            // Verify query plan decorrelates keyword OR into an InitPlan and materializes page CTE
            var capturingJdbc = new CapturingNamedJdbc(source);
            var probed = new JdbcForumReplyAdapter(capturingJdbc);
            assertThat(probed.countForAdmin("PUBLISHED", null, null, "alphahiddentitle")).isEqualTo(2);
            String countPlan = capturingJdbc.explainLast();
            assertThat(countPlan).contains("InitPlan");

            assertThat(probed.pageForAdmin("PUBLISHED", null, null, "alphahiddentitle", 0, 20)).hasSize(2);
            String pagePlan = capturingJdbc.explainLast();
            assertThat(pagePlan).contains("InitPlan");
            assertThat(pagePlan).contains("CTE Scan on page");
            assertThat(pagePlan).doesNotContain("SubPlan");

            // Direct vs parent-cascade delete attribution:
            // hiddenChildDeleted has a direct DELETE event (earlier) AND parent gets a newer DELETE event;
            // direct DELETE must still win for hiddenChildDeleted, while hiddenChildPublished inherits parent DELETE.
            jdbc.update("""
                    INSERT INTO forum.moderation_event(target_type,target_id,operator_id,action,detail)
                    VALUES('REPLY',?,99223,'DELETE','直接删除子回复（旧）'),
                          ('REPLY',?,99223,'DELETE','直接删除子回复（新）'),
                          ('REPLY',?,99224,'RESTORE','非删除事件应忽略')
                    """, hiddenChildDeleted, hiddenChildDeleted, hiddenChildDeleted);
            assertThat(replies.softDeleteWithChildren(hiddenFloor)).contains(2);
            jdbc.update("""
                    INSERT INTO forum.moderation_event(target_type,target_id,operator_id,action,detail)
                    VALUES('REPLY',?,99224,'DELETE','父楼层旧删除'),
                          ('REPLY',?,99224,'DELETE','父楼层级联删除')
                    """, hiddenFloor, hiddenFloor);

            var deletedRows = replies.pageForAdmin("DELETED", hiddenTopic, null, null, 0, 20);
            assertThat(deletedRows).hasSize(3);
            assertThat(deletedRows).extracting(ForumReplyPersistencePort.AdminReplyRecord::id)
                    .containsExactly(hiddenChildDeleted, hiddenChildPublished, hiddenFloor);
            // Direct delete wins over newer parent delete and picks latest direct event
            assertThat(deletedRows.get(0).deletedBy()).isEqualTo(99223L);
            assertThat(deletedRows.get(0).deleteReason()).isEqualTo("直接删除子回复（新）");
            // Cascaded child inherits latest parent delete event
            assertThat(deletedRows.get(1).deletedBy()).isEqualTo(99224L);
            assertThat(deletedRows.get(1).deleteReason()).isEqualTo("父楼层级联删除");
            // Floor itself uses its latest direct delete event
            assertThat(deletedRows.get(2).deletedBy()).isEqualTo(99224L);
            assertThat(deletedRows.get(2).deleteReason()).isEqualTo("父楼层级联删除");
        });
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private static long insert(JdbcTemplate jdbc, long topic, Long parent, long author, String time) {
        return insertWithContent(jdbc, topic, parent, author, "Reply", time);
    }

    private static long insertWithContent(JdbcTemplate jdbc, long topic, Long parent, long author,
                                          String contentHtml, String time) {
        Integer floor = parent == null ? jdbc.queryForObject("SELECT coalesce(max(floor_no),0)+1 FROM forum.reply WHERE topic_id=?",
                Integer.class, topic) : null;
        return jdbc.queryForObject("INSERT INTO forum.reply(topic_id,parent_reply_id,author_id,floor_no,content_html,created_at)"
                + " VALUES(?,?,?,?,?,?) RETURNING id", Long.class, topic, parent, author, floor, contentHtml,
                Timestamp.from(Instant.parse(time)));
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
        public <T> T queryForObject(String sql, SqlParameterSource paramSource, Class<T> requiredType) {
            this.lastSql = sql;
            this.lastParams = paramSource;
            return super.queryForObject(sql, paramSource, requiredType);
        }

        private String explainLast() {
            List<String> lines = super.queryForList("EXPLAIN " + lastSql, lastParams, String.class);
            return String.join("\n", lines);
        }
    }
}
