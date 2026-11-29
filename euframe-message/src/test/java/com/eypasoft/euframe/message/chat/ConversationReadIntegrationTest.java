package com.eypasoft.euframe.message.chat;

import com.eypasoft.euframe.message.chat.adapter.out.persistence.ConversationReadRepository;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;

class ConversationReadIntegrationTest {
    @Test
    void readsMoreThanAThousandMessagesWithAFixedSizeReceiptAndPreservesOtherConversations() {
        var source = PostgresIntegrationDatabase.dataSource();
        var jdbc = new JdbcTemplate(source);
        for (long id : new long[]{9801, 9802, 9803}) jdbc.update("""
                INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at,version,token_version)
                VALUES (?,?,'x','USER',1,now(),now(),0,0)
                """, id, "read_probe_" + id);
        try {
            jdbc.update("INSERT INTO message.chat_message(sender_id,receiver_id,content,status) SELECT 9801,9802,'hello',1 FROM generate_series(1,1200)");
            jdbc.update("INSERT INTO message.chat_message(sender_id,receiver_id,content,status) VALUES(9803,9802,'other',1)");
            long visible = jdbc.queryForObject("SELECT max(id) FROM message.chat_message WHERE sender_id=9801", Long.class);
            long unshown = jdbc.queryForObject("INSERT INTO message.chat_message(sender_id,receiver_id,content,status) "
                    + "VALUES(9801,9802,'not displayed',1) RETURNING id", Long.class);
            var repository = new ConversationReadRepository(new NamedParameterJdbcTemplate(source));
            var result = repository.markRead(9801, 9802, visible);
            assertThat(result.affected()).isEqualTo(1200);
            assertThat(result.readThroughId()).isEqualTo(visible);
            assertThat(jdbc.queryForObject("SELECT status FROM message.chat_message WHERE id=?", Integer.class, unshown)).isEqualTo(1);
            assertThat(repository.markRead(9801, 9802, visible).affected()).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM message.chat_message WHERE sender_id=9803 AND status=1", Long.class)).isEqualTo(1);
            long late = jdbc.queryForObject("INSERT INTO message.chat_message(sender_id,receiver_id,content,status) "
                    + "VALUES(9801,9802,'later',1) RETURNING id", Long.class);
            assertThat(late).isGreaterThan(result.readThroughId());
            assertThat(jdbc.queryForObject("SELECT status FROM message.chat_message WHERE id=?", Integer.class, late)).isEqualTo(1);
        } finally {
            jdbc.update("DELETE FROM message.chat_message WHERE sender_id IN (9801,9803)");
            jdbc.update("DELETE FROM identity.user_account WHERE id IN (9801,9802,9803)");
        }
    }
}
