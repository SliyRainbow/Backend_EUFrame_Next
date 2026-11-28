package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort.BrowserSession;
import com.eypasoft.euframe.testsupport.RedisIntegrationServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class MediaDownloadTicketsIntegrationTest {
    private static final LettuceConnectionFactory CONNECTION = connection();
    private static final StringRedisTemplate REDIS = new StringRedisTemplate(CONNECTION);
    private static final BrowserSession SESSION = new BrowserSession("A".repeat(43));
    private final MediaDownloadTickets tickets = new MediaDownloadTickets(REDIS);

    @AfterAll
    static void close() { CONNECTION.destroy(); }

    @Test
    void wrongAssetOrBrowserCannotUseOrInvalidateTheRightBrowsersTicket() {
        MediaDownloadTickets.Grant grant = tickets.issue(42, SESSION);
        assertThat(grant.ticket()).matches("[A-Za-z0-9_-]{43}");
        assertThat(REDIS.getExpire("media:download:ticket:" + grant.ticket())).isBetween(1L, 300L);
        assertThat(tickets.matches(42, SESSION, grant.ticket())).isTrue();
        assertThat(tickets.matches(43, SESSION, grant.ticket())).isFalse();
        assertThat(tickets.consume(43, SESSION, grant.ticket())).isFalse();
        assertThat(tickets.consume(42, new BrowserSession("B".repeat(43)), grant.ticket())).isFalse();
        assertThat(tickets.consume(42, SESSION, grant.ticket())).isTrue();
        assertThat(tickets.consume(42, SESSION, grant.ticket())).isFalse();
        assertThat(tickets.matches(42, SESSION, grant.ticket())).isFalse();
    }

    @Test
    void twentyConcurrentRequestsConsumeTheTicketExactlyOnce() {
        String ticket = tickets.issue(42, SESSION).ticket();
        long admitted = IntStream.range(0, 20).parallel().filter(i -> tickets.consume(42, SESSION, ticket)).count();
        assertThat(admitted).isEqualTo(1);
        assertThat(tickets.consume(42, SESSION, "malformed")).isFalse();
    }

    private static LettuceConnectionFactory connection() {
        var factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(
                RedisIntegrationServer.host(), RedisIntegrationServer.port()));
        factory.afterPropertiesSet();
        return factory;
    }
}
