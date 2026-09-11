package com.eypasoft.euframe.message.realtime.application;

import com.eypasoft.euframe.testsupport.RedisIntegrationServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;

class SocketStatsRedisIntegrationTest {
    private static final LettuceConnectionFactory CONNECTION_FACTORY = connectionFactory();
    private static final StringRedisTemplate REDIS = new StringRedisTemplate(CONNECTION_FACTORY);
    private final SocketStatsService stats = new SocketStatsService(REDIS);

    @BeforeEach
    void clearRedis() {
        REDIS.getConnectionFactory().getConnection().serverCommands().flushDb();
    }

    @AfterAll
    static void closeConnectionFactory() {
        CONNECTION_FACTORY.destroy();
    }

    @Test
    void countsDistinctUsersAndCleansEverySubscriptionOnDisconnect() {
        stats.handleJoin("episode-7", "session-a", "sub-1", "user-1");
        stats.handleJoin("episode-7", "session-a", "sub-1", "user-1");
        stats.handleJoin("episode-7", "session-b", "sub-2", "user-1");
        stats.handleJoin("episode-7", "session-c", "sub-3", "user-2");

        assertThat(stats.getOnlineCount("episode-7")).isEqualTo(2);
        assertThat(stats.handleDisconnect("session-a")).containsExactly("episode-7");
        assertThat(stats.getOnlineCount("episode-7")).isEqualTo(2);
        assertThat(stats.handleDisconnect("session-b")).containsExactly("episode-7");
        assertThat(stats.getOnlineCount("episode-7")).isEqualTo(1);
    }

    @Test
    void normalUnsubscribeOnlyRemovesItsOwnSubscription() {
        stats.handleJoin("episode-8", "session-a", "sub-1", "user-1");
        stats.handleJoin("episode-9", "session-a", "sub-2", "user-1");

        assertThat(stats.handleLeave("session-a", "sub-1")).isEqualTo("episode-8");
        assertThat(stats.getOnlineCount("episode-8")).isZero();
        assertThat(stats.getOnlineCount("episode-9")).isOne();
    }

    private static LettuceConnectionFactory connectionFactory() {
        RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration(
                RedisIntegrationServer.host(), RedisIntegrationServer.port());
        LettuceConnectionFactory factory = new LettuceConnectionFactory(configuration);
        factory.afterPropertiesSet();
        return factory;
    }
}
