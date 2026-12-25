package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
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

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private static long insert(JdbcTemplate jdbc, long topic, Long parent, long author, String time) {
        Integer floor = parent == null ? jdbc.queryForObject("SELECT coalesce(max(floor_no),0)+1 FROM forum.reply WHERE topic_id=?",
                Integer.class, topic) : null;
        return jdbc.queryForObject("INSERT INTO forum.reply(topic_id,parent_reply_id,author_id,floor_no,content_html,created_at)"
                + " VALUES(?,?,?,?,'Reply',?) RETURNING id", Long.class, topic, parent, author, floor, Timestamp.from(Instant.parse(time)));
    }
}
