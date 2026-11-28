package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.ForumHighlightsService;
import com.eypasoft.euframe.forum.application.port.in.ForumHighlightsUseCase;
import com.eypasoft.euframe.forum.application.port.in.ForumHighlightsUseCase.WriteSlot;
import com.eypasoft.euframe.forum.application.port.out.ForumModerationAuditPort;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ForumHighlightsIntegrationTest {
    private JdbcTemplate jdbc;
    private JdbcForumHighlightStore store;
    private ForumHighlightsUseCase service;
    private long board;
    private long first;
    private long second;
    private static final long EDITOR = 9_992_810;

    @BeforeEach
    void setUp() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        var named = new NamedParameterJdbcTemplate(source);
        store = new JdbcForumHighlightStore(named);
        service = proxy(new JdbcForumModerationAuditAdapter(named));
        jdbc.update("INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at) "
                + "VALUES (?,'highlight-probe','x','EDITOR',1,now(),now())", EDITOR);
        board = jdbc.queryForObject("INSERT INTO forum.board(slug,name) VALUES ('highlight-probe','Highlight board') RETURNING id", Long.class);
        first = topic("First topic");
        second = topic("Second topic");
    }

    @AfterEach
    void cleanup() {
        jdbc.update("UPDATE forum.home_highlight SET topic_id=NULL,enabled=false,recommendation='',starts_at=NULL,ends_at=NULL,updated_by=NULL");
        jdbc.update("DELETE FROM forum.moderation_event WHERE operator_id=?", EDITOR);
        jdbc.update("DELETE FROM forum.topic WHERE board_id=?", board);
        jdbc.update("DELETE FROM forum.board WHERE id=?", board);
        jdbc.update("DELETE FROM identity.user_account WHERE id=?", EDITOR);
    }

    @Test
    void schedulesPermissionsAndAccountStandingAreAppliedOnEveryPublicRead() {
        service.replace(writes(first, second), EDITOR);
        assertThat(store.listPublic()).extracting(ForumHighlightsUseCase.Highlight::title).containsExactly("First topic", "Second topic");
        jdbc.update("UPDATE forum.home_highlight SET starts_at=now()+interval '1 day' WHERE position=1");
        assertThat(store.listPublic()).hasSize(1);
        jdbc.update("UPDATE forum.home_highlight SET starts_at=NULL,ends_at=now()-interval '1 second' WHERE position=1");
        assertThat(store.listPublic()).hasSize(1);
        jdbc.update("UPDATE forum.home_highlight SET ends_at=NULL WHERE position=1");
        jdbc.update("UPDATE forum.topic SET view_access='VIP' WHERE id=?", first);
        assertThat(store.listPublic()).hasSize(1);
        jdbc.update("UPDATE forum.topic SET status='HIDDEN' WHERE id=?", second);
        assertThat(store.listPublic()).isEmpty();
        jdbc.update("UPDATE forum.topic SET status='PUBLISHED',view_access='PUBLIC' WHERE board_id=?", board);
        jdbc.update("UPDATE forum.board SET view_access='SIGNIN' WHERE id=?", board);
        assertThat(store.listPublic()).isEmpty();
        jdbc.update("UPDATE forum.board SET view_access='PUBLIC',status='HIDDEN' WHERE id=?", board);
        assertThat(store.listPublic()).isEmpty();
        jdbc.update("UPDATE forum.board SET status='ACTIVE' WHERE id=?", board);
        jdbc.update("UPDATE identity.user_account SET status=0 WHERE id=?", EDITOR);
        assertThat(store.listPublic()).isEmpty();
    }

    @Test
    void swappingPositionsIsAtomicAndDoesNotChangeTopicFlags() {
        service.replace(writes(first, second), EDITOR);
        service.replace(writes(second, first), EDITOR);
        assertThat(store.listPublic()).extracting(ForumHighlightsUseCase.Highlight::topicId)
                .containsExactly(Long.toString(second), Long.toString(first));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM forum.topic WHERE board_id=? AND (featured OR pinned_scope <> 'NONE')",
                Integer.class, board)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM forum.moderation_event WHERE operator_id=?", Integer.class, EDITOR)).isEqualTo(4);
        var plan = jdbc.queryForList("EXPLAIN (ANALYZE, BUFFERS) SELECT t.id FROM forum.home_highlight h "
                + "JOIN forum.topic t ON t.id=h.topic_id WHERE h.enabled ORDER BY h.position LIMIT 5", String.class);
        assertThat(plan).anyMatch(line -> line.contains("Limit"));
    }

    @Test
    void auditFailureRollsBackTheEntireSet() {
        var previous = store.listSlots(false);
        var failing = proxy((type, id, operator, action, detail) -> { throw new IllegalStateException("audit unavailable"); });
        assertThatThrownBy(() -> failing.replace(writes(first, second), EDITOR)).isInstanceOf(IllegalStateException.class);
        assertThat(store.listSlots(false)).isEqualTo(previous);
    }

    @Test
    void concurrentEditorsCannotSilentlyOverwriteEachOther() throws Exception {
        var original = writes(first, second);
        var gate = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var attempts = IntStream.range(0, 2).mapToObj(i -> workers.submit(() -> {
                gate.await();
                try {
                    service.replace(original, EDITOR);
                    return true;
                } catch (BusinessException conflict) {
                    assertThat(conflict.getStatus()).isEqualTo(409);
                    return false;
                }
            })).toList();
            gate.countDown();
            int successes = 0;
            for (var attempt : attempts) if (attempt.get(10, TimeUnit.SECONDS)) successes++;
            assertThat(successes).isEqualTo(1);
        }
    }

    private long topic(String title) {
        return jdbc.queryForObject("INSERT INTO forum.topic(board_id,author_id,title,content_html,status,published_at) "
                + "VALUES (?, ?, ?, '<p>Body</p>', 'PUBLISHED',now()) RETURNING id", Long.class, board, EDITOR, title);
    }

    private List<WriteSlot> writes(long firstId, long secondId) {
        return store.listSlots(false).stream().map(slot -> new WriteSlot(slot.position(),
                slot.position() == 1 ? Long.valueOf(firstId) : slot.position() == 2 ? Long.valueOf(secondId) : null, "推荐", slot.position() <= 2,
                null, null, slot.version())).toList();
    }

    private ForumHighlightsUseCase proxy(ForumModerationAuditPort audit) {
        var proxy = new ProxyFactory(new ForumHighlightsService(store, audit));
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(PostgresIntegrationDatabase.dataSource()),
                new AnnotationTransactionAttributeSource()));
        return (ForumHighlightsUseCase) proxy.getProxy();
    }
}
