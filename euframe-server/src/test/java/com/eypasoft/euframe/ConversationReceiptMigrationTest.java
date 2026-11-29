package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import static org.assertj.core.api.Assertions.assertThat;

class ConversationReceiptMigrationTest {
    @Test
    void pendingReadReceiptsBecomeWatermarksWithoutChangingMessagesOrDeliveryState() {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("139").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at)
                    VALUES(9949001,'receipt-sender','test','USER',1,now(),now()),
                          (9949002,'receipt-reader','test','USER',1,now(),now())
                    """);
            jdbc.update("""
                    INSERT INTO message.chat_message(id,sender_id,receiver_id,content,type,status)
                    VALUES(9949101,9949001,9949002,'First',1,2),(9949102,9949001,9949002,'Second',1,2)
                    """);
            String eventId = "3d376245-1889-4848-a27a-0eb54a149300";
            jdbc.update("""
                    INSERT INTO message.outbox_event(id,aggregate_type,aggregate_id,event_type,payload)
                    VALUES(CAST(? AS uuid),'CHAT_CONVERSATION','9949001:9949002','PRIVATE_CONVERSATION_READ',
                        '{"senderId":9949001,"messageIds":[9949101,9949102]}'::jsonb)
                    """, eventId);
            String messageFacts = "SELECT id,sender_id,receiver_id,content,type,status,created_at "
                    + "FROM message.chat_message WHERE sender_id=9949001 ORDER BY id";
            var messages = jdbc.queryForList(messageFacts);
            Flyway.configure().dataSource(source).load().migrate();
            assertThat(jdbc.queryForMap("""
                    SELECT payload->>'senderId' AS sender, payload->>'readerId' AS reader,
                           payload->>'readThroughId' AS watermark, jsonb_exists(payload, 'messageIds') AS obsolete,
                           status, attempts FROM message.outbox_event WHERE id=CAST(? AS uuid)
                    """, eventId)).containsEntry("sender", "9949001").containsEntry("reader", "9949002")
                    .containsEntry("watermark", "9949102").containsEntry("obsolete", false)
                    .containsEntry("status", "PENDING").containsEntry("attempts", 0);
            assertThat(jdbc.queryForList(messageFacts)).isEqualTo(messages);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM message.chat_message WHERE sender_id=9949001 AND client_id IS NOT NULL",
                    Long.class)).isZero();
        }
    }
}
