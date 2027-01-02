package com.eypasoft.euframe.message.chat;

import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.message.chat.adapter.out.persistence.ChatMessage;
import com.eypasoft.euframe.message.chat.adapter.out.persistence.ChatMessageRepository;
import com.eypasoft.euframe.message.chat.adapter.out.persistence.JpaChatMessagePersistenceAdapter;
import com.eypasoft.euframe.message.chat.application.query.ChatMessageView;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;

class ChatHistoryPersistenceIntegrationTest {
    @Test
    void cursorKeepsEarlierMessagesStableDuringNewArrivalsAndIsolatesParticipants() {
        var source = PostgresIntegrationDatabase.dataSource();
        var jdbc = new JdbcTemplate(source);
        var factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(ChatMessage.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(java.util.Map.of("hibernate.physical_naming_strategy",
                "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));
        factory.afterPropertiesSet();
        long first = 9860820;
        long second = 9860821;
        long outsider = 9860822;
        try {
            var repository = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(factory.getObject()))
                    .getRepository(ChatMessageRepository.class);
            var adapter = new JpaChatMessagePersistenceAdapter(repository, null);
            for (long user : new long[]{first, second, outsider}) {
                jdbc.update("""
                        INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at,version,token_version)
                        VALUES (?,?,'x','USER',1,now(),now(),0,0)
                        """, user, "history-probe-" + user);
            }
            var ids = new ArrayList<Long>();
            for (int i = 0; i < 5; i++) ids.add(insert(jdbc, i % 2 == 0 ? first : second, i % 2 == 0 ? second : first));

            var latest = adapter.history(first, second, null, new PageWindow(0, 2));
            assertThat(latest.content()).extracting(ChatMessageView::id).containsExactly(ids.get(4), ids.get(3));
            assertThat(latest.last()).isFalse();
            assertThat(latest.totalElements()).isEqualTo(3L);

            var mirrored = adapter.history(second, first, null, new PageWindow(0, 2));
            assertThat(mirrored.content()).extracting(ChatMessageView::id).containsExactly(ids.get(4), ids.get(3));
            assertThat(mirrored.last()).isFalse();

            long arrival = insert(jdbc, first, second);
            insert(jdbc, outsider, first);

            var earlier = adapter.history(first, second, ids.get(3), new PageWindow(0, 2));
            assertThat(earlier.content()).extracting(ChatMessageView::id).containsExactly(ids.get(2), ids.get(1));
            assertThat(earlier.last()).isFalse();
            assertThat(earlier.totalElements()).isEqualTo(3L);

            var tail = adapter.history(first, second, ids.get(1), new PageWindow(0, 2));
            assertThat(tail.content()).extracting(ChatMessageView::id).containsExactly(ids.getFirst());
            assertThat(tail.last()).isTrue();
            assertThat(tail.totalElements()).isEqualTo(1L);

            var exactMultiple = adapter.history(first, second, ids.get(2), new PageWindow(0, 2));
            assertThat(exactMultiple.content()).extracting(ChatMessageView::id).containsExactly(ids.get(1), ids.getFirst());
            assertThat(exactMultiple.last()).isTrue();
            assertThat(exactMultiple.totalElements()).isEqualTo(2L);

            var exactOffsetLastPage = adapter.history(first, second, null, new PageWindow(2, 2));
            assertThat(exactOffsetLastPage.content()).extracting(ChatMessageView::id).containsExactly(ids.get(1), ids.getFirst());
            assertThat(exactOffsetLastPage.last()).isTrue();
            assertThat(exactOffsetLastPage.totalElements()).isEqualTo(6L);
            assertThat(adapter.history(first, second, null, new PageWindow(0, 1)).content())
                    .extracting(ChatMessageView::id).containsExactly(arrival);

            var beforeOldest = adapter.history(first, second, ids.getFirst(), new PageWindow(0, 2));
            assertThat(beforeOldest.content()).isEmpty();
            assertThat(beforeOldest.last()).isTrue();
            assertThat(beforeOldest.totalElements()).isZero();

            var isolated = adapter.history(outsider, second, null, new PageWindow(0, 2));
            assertThat(isolated.content()).isEmpty();
            assertThat(isolated.last()).isTrue();
            assertThat(isolated.totalElements()).isZero();

            var selfChat = adapter.history(first, first, null, new PageWindow(0, 2));
            assertThat(selfChat.content()).isEmpty();
            assertThat(selfChat.last()).isTrue();
            assertThat(selfChat.totalElements()).isZero();
        } finally {
            jdbc.update("DELETE FROM message.chat_message WHERE sender_id IN (?,?,?) OR receiver_id IN (?,?,?)",
                    first, second, outsider, first, second, outsider);
            jdbc.update("DELETE FROM identity.user_account WHERE id IN (?,?,?)", first, second, outsider);
            factory.destroy();
        }
    }

    private long insert(JdbcTemplate jdbc, long from, long to) {
        return jdbc.queryForObject("""
                INSERT INTO message.chat_message(sender_id,receiver_id,content,type,status,created_at)
                VALUES (?,?,'history probe',1,1,now()) RETURNING id
                """, Long.class, from, to);
    }

    @Test
    void recentConversationsFiltersByUnreadOnlyKeywordWildcardsAndExcludesRecalledContent() {
        var source = PostgresIntegrationDatabase.dataSource();
        var jdbc = new JdbcTemplate(source);
        var factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(ChatMessage.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(java.util.Map.of("hibernate.physical_naming_strategy",
                "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));
        factory.afterPropertiesSet();
        long viewer = 9860830;
        long peerUnread = 9860831;
        long peerRead = 9860832;
        long peerWildcard = 9860833;
        long peerRecalled = 9860834;
        long[] users = {viewer, peerUnread, peerRead, peerWildcard, peerRecalled};
        try {
            var repository = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(factory.getObject()))
                    .getRepository(ChatMessageRepository.class);
            var adapter = new JpaChatMessagePersistenceAdapter(repository, null);
            for (long user : users) {
                jdbc.update("""
                        INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at,version,token_version)
                        VALUES (?,?,'x','USER',1,now(),now(),0,0)
                        """, user, "conv-filter-probe-" + user);
            }
            jdbc.update("""
                    INSERT INTO message.chat_message(sender_id,receiver_id,content,type,status,created_at)
                    VALUES (?,?,'Shipping ETA for order',1,1,now())
                    """, peerUnread, viewer);
            jdbc.update("""
                    INSERT INTO message.chat_message(sender_id,receiver_id,content,type,status,created_at)
                    VALUES (?,?,'Already read hello',1,2,now())
                    """, peerRead, viewer);
            jdbc.update("""
                    INSERT INTO message.chat_message(sender_id,receiver_id,content,type,status,created_at)
                    VALUES (?,?,'Discount 50%_off\\deal',1,1,now())
                    """, peerWildcard, viewer);
            jdbc.update("""
                    INSERT INTO message.chat_message(sender_id,receiver_id,content,type,status,created_at,recalled_at)
                    VALUES (?,?,'secret recalled keyword',1,1,now(),now())
                    """, peerRecalled, viewer);

            var unreadOnly = adapter.recentConversations(viewer, null, java.util.List.of(), true, new PageWindow(0, 20));
            assertThat(unreadOnly).extracting(ChatMessageView::senderId)
                    .containsExactlyInAnyOrder(peerUnread, peerWildcard, peerRecalled)
                    .doesNotContain(peerRead);

            var byContent = adapter.recentConversations(viewer, "shipping", java.util.List.of(), false, new PageWindow(0, 20));
            assertThat(byContent).extracting(ChatMessageView::senderId).containsExactly(peerUnread);

            var byPeerId = adapter.recentConversations(viewer, "nomatch", java.util.List.of(peerRead), false, new PageWindow(0, 20));
            assertThat(byPeerId).extracting(ChatMessageView::senderId).containsExactly(peerRead);

            var combined = adapter.recentConversations(viewer, "nomatch", java.util.List.of(peerRead, peerUnread), true,
                    new PageWindow(0, 20));
            assertThat(combined).extracting(ChatMessageView::senderId).containsExactly(peerUnread);

            var wildcardLiteral = adapter.recentConversations(viewer, "50%_off\\", java.util.List.of(), false,
                    new PageWindow(0, 20));
            assertThat(wildcardLiteral).extracting(ChatMessageView::senderId).containsExactly(peerWildcard);

            var recalledExcluded = adapter.recentConversations(viewer, "recalled", java.util.List.of(), false,
                    new PageWindow(0, 20));
            assertThat(recalledExcluded).isEmpty();
        } finally {
            jdbc.update("DELETE FROM message.chat_message WHERE sender_id IN (?,?,?,?,?) OR receiver_id IN (?,?,?,?,?)",
                    viewer, peerUnread, peerRead, peerWildcard, peerRecalled,
                    viewer, peerUnread, peerRead, peerWildcard, peerRecalled);
            jdbc.update("DELETE FROM identity.user_account WHERE id IN (?,?,?,?,?)",
                    viewer, peerUnread, peerRead, peerWildcard, peerRecalled);
            factory.destroy();
        }
    }
}
