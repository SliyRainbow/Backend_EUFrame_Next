package com.eypasoft.euframe.message.chat;

import com.eypasoft.euframe.message.chat.adapter.out.persistence.ChatMessage;
import com.eypasoft.euframe.message.chat.adapter.out.persistence.ChatMessageRepository;
import com.eypasoft.euframe.message.chat.adapter.out.persistence.ConversationReadRepository;
import com.eypasoft.euframe.message.chat.adapter.out.persistence.JpaChatMessagePersistenceAdapter;
import com.eypasoft.euframe.message.chat.adapter.out.realtime.ChatMessageOutboxAdapter;
import com.eypasoft.euframe.message.chat.application.MessageService;
import com.eypasoft.euframe.message.chat.application.command.SendPrivateMessage;
import com.eypasoft.euframe.message.chat.application.port.out.ChatMessageEventPort;
import com.eypasoft.euframe.message.chat.application.query.ChatMessageView;
import com.eypasoft.euframe.message.realtime.RealtimeOutboxService;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChatMessageTransactionIntegrationTest {
    private static final long SENDER = 9_879_101L;
    private static final long READER = 9_879_102L;
    private static final long OUTSIDER = 9_879_103L;
    private JdbcTemplate jdbc;
    private LocalContainerEntityManagerFactoryBean factory;
    private JpaChatMessagePersistenceAdapter persistence;
    private ChatMessageOutboxAdapter events;
    private IdentityAccountDirectory accounts;
    private MessageService service;

    @BeforeEach
    void setUp() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        cleanup();
        for (long user : new long[]{SENDER, READER, OUTSIDER}) {
            jdbc.update("""
                    INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at,version,token_version)
                    VALUES (?,?,'x','USER',1,now(),now(),0,0)
                    """, user, "chat-transaction-" + user);
        }
        factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(ChatMessage.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of("hibernate.physical_naming_strategy",
                "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));
        factory.afterPropertiesSet();
        var repository = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(factory.getObject()))
                .getRepository(ChatMessageRepository.class);
        var named = new NamedParameterJdbcTemplate(jdbc);
        persistence = new JpaChatMessagePersistenceAdapter(repository, new ConversationReadRepository(named));
        events = new ChatMessageOutboxAdapter(new RealtimeOutboxService(named,
                new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)));
        accounts = mock(IdentityAccountDirectory.class);
        when(accounts.isActive(READER)).thenReturn(true);
        service = proxied(events);
    }

    @AfterEach
    void tearDown() {
        cleanup();
        if (factory != null) factory.destroy();
    }

    @Test
    void eventFailureRollsBackMessageAndOutboxTogether() {
        var failing = new ChatMessageEventPort() {
            @Override
            public void created(ChatMessageView message, long senderId, String clientId) {
                events.created(message, senderId, clientId);
                throw new IllegalStateException("Outbox boundary failed");
            }
            @Override
            public void read(long senderId, long messageId) { events.read(senderId, messageId); }
            @Override
            public void conversationRead(long senderId, long readerId, Long readThroughId) {
                events.conversationRead(senderId, readerId, readThroughId);
            }
        };
        service = proxied(failing);
        assertThrows(IllegalStateException.class, () -> service.sendPrivateMessage(SENDER, message("rollback")));
        assertThat(messageCount()).isZero();
        assertThat(outboxCount()).isZero();
        assertThat(summaryCount(SENDER)).isZero();
        assertThat(summaryCount(READER)).isZero();
    }

    @Test
    void bidirectionalSendsUpdateConversationSummaryAndInboxOrderingForBothParticipants() {
        when(accounts.isActive(SENDER)).thenReturn(true);
        when(accounts.isActive(OUTSIDER)).thenReturn(true);

        service.sendPrivateMessage(SENDER, message("first"));
        long firstId = service.historyWithUser(SENDER, READER, 0, 10, null).content().getFirst().id();
        assertThat(summaryLastMessageId(SENDER, READER)).isEqualTo(firstId);
        assertThat(summaryLastMessageId(READER, SENDER)).isEqualTo(firstId);
        assertThat(service.listConversations(SENDER, 0, 10))
                .extracting(c -> c.otherUserId(), c -> c.lastMessageId())
                .containsExactly(tuple(READER, firstId));
        assertThat(service.listConversations(READER, 0, 10))
                .extracting(c -> c.otherUserId(), c -> c.lastMessageId())
                .containsExactly(tuple(SENDER, firstId));

        service.sendPrivateMessage(OUTSIDER, new SendPrivateMessage(READER, "second", null));
        long secondId = service.historyWithUser(OUTSIDER, READER, 0, 10, null).content().getFirst().id();
        assertThat(service.listConversations(READER, 0, 10))
                .extracting(c -> c.otherUserId(), c -> c.lastMessageId())
                .containsExactly(
                        tuple(OUTSIDER, secondId),
                        tuple(SENDER, firstId));

        service.sendPrivateMessage(READER, new SendPrivateMessage(SENDER, "reply", null));
        long replyId = service.historyWithUser(READER, SENDER, 0, 10, null).content().getFirst().id();
        assertThat(replyId).isGreaterThan(secondId);
        assertThat(summaryLastMessageId(SENDER, READER)).isEqualTo(replyId);
        assertThat(summaryLastMessageId(READER, SENDER)).isEqualTo(replyId);
        assertThat(service.listConversations(READER, 0, 10))
                .extracting(c -> c.otherUserId(), c -> c.lastMessageId(), c -> c.lastMessage())
                .containsExactly(
                        tuple(SENDER, replyId, "reply"),
                        tuple(OUTSIDER, secondId, "second"));
        assertThat(service.listConversations(SENDER, 0, 10))
                .extracting(c -> c.otherUserId(), c -> c.lastMessageId(), c -> c.lastMessage())
                .containsExactly(tuple(READER, replyId, "reply"));
    }

    @Test
    void persistedEventsKeepTextEncodingExactIdsAndClientCorrelation() throws Exception {
        service.sendPrivateMessage(SENDER, new SendPrivateMessage(READER, " <hello> ", "tmp:echo-1"));
        var replay = service.sendPrivateMessage(SENDER, new SendPrivateMessage(READER, "<hello>", "tmp:echo-1")).orElseThrow();
        assertThat(replay.clientId()).isEqualTo("tmp:echo-1");
        assertThat(outboxCount()).isEqualTo(1);
        assertThat(messageCount()).isEqualTo(1);
        var history = service.historyWithUser(SENDER, READER, 0, 30, null);
        assertThat(history.content()).hasSize(1);
        assertThat(history.content().getFirst().content()).isEqualTo("&lt;hello&gt;");
        var payload = new ObjectMapper().readTree(jdbc.queryForObject(
                "SELECT payload::text FROM message.outbox_event WHERE payload->>'senderId'=?", String.class, Long.toString(SENDER)));
        assertThat(payload.path("message").path("id").isTextual()).isTrue();
        assertThat(payload.path("message").path("id").asText()).isEqualTo(history.content().getFirst().id().toString());
        assertThat(payload.path("message").path("senderId").asText()).isEqualTo(Long.toString(SENDER));
        assertThat(payload.path("message").path("content").asText()).isEqualTo("&lt;hello&gt;");
        assertThat(payload.path("clientId").asText()).isEqualTo("tmp:echo-1");
    }

    @Test
    void readTransitionsRemainRecipientScopedAndIdempotent() {
        service.sendPrivateMessage(SENDER, message("before"));
        long id = service.historyWithUser(SENDER, READER, 0, 30, null).content().getFirst().id();
        service.markMessageAsRead(SENDER, id);
        assertThat(service.countUnreadTotal(READER)).isEqualTo(1);
        jdbc.update("INSERT INTO message.chat_message(sender_id,receiver_id,content,status) VALUES(?,?,'other',1)", OUTSIDER, READER);
        assertThat(service.markConversationAsRead(READER, SENDER, id)).isEqualTo(1);
        assertThat(service.markConversationAsRead(READER, SENDER, id)).isZero();
        assertThat(service.countUnreadTotal(READER)).isEqualTo(1);
        service.sendPrivateMessage(SENDER, message("after"));
        assertThat(service.countUnreadTotal(READER)).isEqualTo(2);
        assertThat(service.historyWithUser(SENDER, READER, 0, 30, id).content()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM message.outbox_event "
                + "WHERE aggregate_type='CHAT_CONVERSATION' AND aggregate_id=?", Long.class, SENDER + ":" + READER)).isEqualTo(1);
    }

    @Test
    void concurrentReadWaitsForSendCommitAndIncludesItsAllocatedId() throws Exception {
        var allocated = new AtomicLong();
        var writerPaused = new CountDownLatch(1);
        var releaseWriter = new CountDownLatch(1);
        var readerStarted = new CountDownLatch(1);
        var pausing = new ChatMessageEventPort() {
            @Override
            public void created(ChatMessageView message, long senderId, String clientId) {
                events.created(message, senderId, clientId);
                allocated.set(message.id());
                writerPaused.countDown();
                try {
                    if (!releaseWriter.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Writer was not released");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
            }
            @Override
            public void read(long senderId, long messageId) { events.read(senderId, messageId); }
            @Override
            public void conversationRead(long senderId, long readerId, Long readThroughId) {
                events.conversationRead(senderId, readerId, readThroughId);
            }
        };
        service = proxied(pausing);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var writer = executor.submit(() -> service.sendPrivateMessage(SENDER, message("concurrent")));
            assertThat(writerPaused.await(5, TimeUnit.SECONDS)).isTrue();
            var reader = executor.submit(() -> {
                readerStarted.countDown();
                return service.markConversationAsRead(READER, SENDER, allocated.get());
            });
            assertThat(readerStarted.await(5, TimeUnit.SECONDS)).isTrue();
            try {
                assertThrows(TimeoutException.class, () -> reader.get(200, TimeUnit.MILLISECONDS));
            } finally {
                releaseWriter.countDown();
            }
            writer.get(5, TimeUnit.SECONDS);
            assertThat(reader.get(5, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT status FROM message.chat_message WHERE id=?", Integer.class, allocated.get())).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT payload->>'readThroughId' FROM message.outbox_event "
                    + "WHERE aggregate_type='CHAT_CONVERSATION' AND aggregate_id=?", String.class, SENDER + ":" + READER))
                    .isEqualTo(Long.toString(allocated.get()));
        } finally {
            releaseWriter.countDown();
        }
    }

    private MessageService proxied(ChatMessageEventPort port) {
        var target = new MessageService(persistence, accounts, port);
        var manager = new JpaTransactionManager(factory.getObject());
        manager.setDataSource(jdbc.getDataSource());
        var proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return (MessageService) proxy.getProxy();
    }

    private SendPrivateMessage message(String text) { return new SendPrivateMessage(READER, text, null); }
    private long messageCount() {
        return jdbc.queryForObject("SELECT count(*) FROM message.chat_message WHERE sender_id=?", Long.class, SENDER);
    }
    private long outboxCount() {
        return jdbc.queryForObject("SELECT count(*) FROM message.outbox_event WHERE payload->>'senderId'=?", Long.class, Long.toString(SENDER));
    }
    private long summaryCount(long userId) {
        return jdbc.queryForObject("SELECT count(*) FROM message.chat_conversation_summary WHERE user_id=?", Long.class, userId);
    }
    private Long summaryLastMessageId(long userId, long peerId) {
        return jdbc.queryForObject(
                "SELECT last_message_id FROM message.chat_conversation_summary WHERE user_id=? AND peer_id=?",
                Long.class, userId, peerId);
    }
    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM message.outbox_event WHERE payload->>'senderId' IN (?,?,?)",
                Long.toString(SENDER), Long.toString(READER), Long.toString(OUTSIDER));
        jdbc.update("DELETE FROM message.chat_message WHERE sender_id IN (?,?,?) OR receiver_id IN (?,?,?)",
                SENDER, READER, OUTSIDER, SENDER, READER, OUTSIDER);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?,?,?)", SENDER, READER, OUTSIDER);
    }
}
