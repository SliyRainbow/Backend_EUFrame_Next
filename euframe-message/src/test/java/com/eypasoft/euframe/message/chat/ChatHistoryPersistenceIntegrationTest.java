package com.eypasoft.euframe.message.chat;

import com.eypasoft.euframe.message.chat.adapter.out.persistence.ChatMessage;
import com.eypasoft.euframe.message.chat.adapter.out.persistence.ChatMessageRepository;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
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
            for (long user : new long[]{first, second, outsider}) {
                jdbc.update("""
                        INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at,version,token_version)
                        VALUES (?,?,'x','USER',1,now(),now(),0,0)
                        """, user, "history-probe-" + user);
            }
            var ids = new ArrayList<Long>();
            for (int i = 0; i < 5; i++) ids.add(insert(jdbc, i % 2 == 0 ? first : second, i % 2 == 0 ? second : first));
            var latest = repository.findHistoryPage(first, second, null, PageRequest.of(0, 2));
            assertThat(latest.getContent()).extracting(ChatMessage::getId).containsExactly(ids.get(4), ids.get(3));
            assertThat(latest.getTotalElements()).isEqualTo(5);
            insert(jdbc, first, second);
            insert(jdbc, outsider, first);
            var earlier = repository.findHistoryPage(first, second, ids.get(3), PageRequest.of(0, 2));
            assertThat(earlier.getContent()).extracting(ChatMessage::getId).containsExactly(ids.get(2), ids.get(1));
            assertThat(earlier.hasNext()).isTrue();
            assertThat(repository.findHistoryPage(first, second, ids.get(1), PageRequest.of(0, 2)).getContent())
                    .extracting(ChatMessage::getId).containsExactly(ids.getFirst());
            assertThat(repository.findHistoryPage(outsider, second, null, PageRequest.of(0, 2))).isEmpty();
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
}
