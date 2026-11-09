package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.forum.adapter.out.persistence.JdbcForumReplyAdapter;
import com.eypasoft.euframe.forum.adapter.out.sanitization.JsoupForumContentSanitizer;
import com.eypasoft.euframe.forum.application.port.in.ForumReplyUseCase;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.forum.application.port.out.ForumGrowthPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;

class ForumReplyTransactionIntegrationTest {
    @Test
    void failedTopicUpdateRollsBackReplyAndTopicCounterThroughSpringProxy() {
        var source = PostgresIntegrationDatabase.dataSource();
        var jdbc = new JdbcTemplate(source);
        jdbc.update("""
                INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at)
                VALUES(99121,'reply-transaction-author','x','USER',1,now(),now()),
                      (99122,'reply-transaction-replier','x','USER',1,now(),now())
                """);
        long board = jdbc.queryForObject("INSERT INTO forum.board(slug,name) VALUES ('tx-reply-probe','Probe') RETURNING id", Long.class);
        long topic = jdbc.queryForObject("INSERT INTO forum.topic(board_id,author_id,title,content_html,status,published_at) "
                + "VALUES (?,99121,'Probe','<p>body</p>','PUBLISHED',now()) RETURNING id", Long.class, board);
        try {
            var topics = mock(ForumTopicPersistencePort.class);
            when(topics.findByIdForUpdate(topic)).thenReturn(Optional.of(new ForumTopicPersistencePort.TopicRecord(
                    topic, board, "tx-reply-probe", "Probe", 99121, "DISCUSSION", null, "Probe", "<p>body</p>", "",
                    "PUBLISHED", "PUBLIC", false, "NONE", false, 0, 0, 0, 0, 0, "PUBLIC",
                    Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, java.util.List.of(), true)));
            var authors = mock(ForumAuthorDirectoryPort.class);
            when(authors.findByIds(any())).thenReturn(Map.of());
            var growth = mock(ForumGrowthPort.class);
            doThrow(new IllegalStateException("topic update unavailable")).when(topics).syncHotScore(topic);
            var notifications = mock(ForumNotificationPort.class);
            var raw = new ForumReplyService(topics, new JdbcForumReplyAdapter(new NamedParameterJdbcTemplate(source)),
                    authors, new JsoupForumContentSanitizer(), growth, notifications,
                    new ForumMentionNotifier(authors, notifications), mock(UserSanctionQuery.class), mock(ForumDiscussionAccess.class));
            var proxy = new ProxyFactory(raw);
            proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(source), new AnnotationTransactionAttributeSource()));
            var service = (ForumReplyUseCase) proxy.getProxy();
            assertThatThrownBy(() -> service.createReply(topic, 99122, new ForumReplyUseCase.CreateReply("<p>reply</p>", null, null)))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM forum.reply WHERE topic_id=?", Long.class, topic)).isZero();
            assertThat(jdbc.queryForObject("SELECT reply_count FROM forum.topic WHERE id=?", Long.class, topic)).isZero();
        } finally {
            jdbc.update("DELETE FROM forum.reply WHERE topic_id=?", topic);
            jdbc.update("DELETE FROM forum.topic WHERE id=?", topic);
            jdbc.update("DELETE FROM forum.board WHERE id=?", board);
            jdbc.update("DELETE FROM identity.user_account WHERE id IN (99121,99122)");
        }
    }
}
