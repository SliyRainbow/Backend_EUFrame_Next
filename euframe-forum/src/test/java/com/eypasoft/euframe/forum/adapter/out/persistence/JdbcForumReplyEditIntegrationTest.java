package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.application.port.in.ForumReplyUseCase.ReplySort;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcForumReplyEditIntegrationTest {
    @Test
    void updatesPublishedReplyContentSetsEditedAtAndRejectsDeletedReply() {
        var source = PostgresIntegrationDatabase.dataSource();
        var jdbc = new JdbcTemplate(source);
        var replies = new JdbcForumReplyAdapter(new NamedParameterJdbcTemplate(source));
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            jdbc.update("""
                    INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at)
                    VALUES (99311, 'edit-reply-author', 'x', 'USER', 1, now(), now()),
                           (99312, 'edit-reply-liker', 'x', 'USER', 1, now(), now())
                    """);
            long board = jdbc.queryForObject(
                    "INSERT INTO forum.board(slug, name) VALUES ('edit-reply-board', '编辑测试') RETURNING id",
                    Long.class);
            long topic = jdbc.queryForObject("""
                    INSERT INTO forum.topic(board_id, author_id, title, content_html, status, published_at)
                    VALUES (?, 99311, 'Topic', '<p>Body</p>', 'PUBLISHED', now()) RETURNING id
                    """, Long.class, board);

            var floor = replies.insertFloor(topic, 99311L, "<p>原文</p>").orElseThrow();
            assertThat(floor.editedAt()).isNull();
            replies.addReplyReaction(floor.id(), 99312L);

            var updated = replies.updateContent(topic, floor.id(), "<p>修正后的正文</p>").orElseThrow();
            assertThat(updated.contentHtml()).isEqualTo("<p>修正后的正文</p>");
            assertThat(updated.editedAt()).isNotNull();
            assertThat(updated.floorNo()).isEqualTo(floor.floorNo());
            assertThat(updated.reactionCount()).isEqualTo(1L);

            var listed = replies.listFloors(topic, null, 10, ReplySort.OLDEST, null);
            assertThat(listed).hasSize(1);
            assertThat(listed.getFirst().editedAt()).isEqualTo(updated.editedAt());

            replies.softDeleteWithChildren(floor.id());
            assertThat(replies.updateContent(topic, floor.id(), "<p>已删后不可改</p>")).isEmpty();
        });
    }
}
