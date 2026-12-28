package com.eypasoft.euframe.message.realtime.application;

import com.eypasoft.euframe.testsupport.RedisIntegrationServer;
import com.eypasoft.euframe.message.realtime.adapter.out.redis.RedisSocketPresenceStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SocketStatsRedisIntegrationTest {
    private static final LettuceConnectionFactory CONNECTION_FACTORY = connectionFactory();
    private static final StringRedisTemplate REDIS = new StringRedisTemplate(CONNECTION_FACTORY);
    private static final LettuceConnectionFactory APPLICATION_CONNECTION_FACTORY = applicationConnectionFactory();
    private static final StringRedisTemplate APPLICATION_REDIS = new StringRedisTemplate(APPLICATION_CONNECTION_FACTORY);
    private final SocketStatsService stats = new SocketStatsService(
            new RedisSocketPresenceStore(APPLICATION_REDIS, Duration.ofSeconds(90)), sid -> true);

    @BeforeEach
    void clearRedis() {
        REDIS.getConnectionFactory().getConnection().serverCommands().flushDb();
    }

    @AfterAll
    static void closeConnectionFactory() {
        APPLICATION_CONNECTION_FACTORY.destroy();
        CONNECTION_FACTORY.destroy();
    }

    @Test
    void emptyRoomCanBeReadWithApplicationPermissions() {
        assertThat(stats.getOnlineCount("episode:756")).isZero();
    }

    @Test
    void presenceGrantsDoNotAllowUnrelatedKeysOrRedisAdministration() {
        assertThatThrownBy(() -> APPLICATION_REDIS.opsForValue().get("unrelated:private-key"))
                .rootCause().hasMessageContaining("NOPERM");
        try (var connection = APPLICATION_CONNECTION_FACTORY.getConnection()) {
            assertThatThrownBy(() -> connection.serverCommands().getConfig("aclfile"))
                    .rootCause().hasMessageContaining("NOPERM");
        }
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

    @Test
    void twoSubscriptionsInOneRoomSurviveLeavingEitherOneAndRepeatedEvents() {
        stats.handleJoin("episode-7", "session-a", "sub-1", "user-1");
        stats.handleJoin("episode-7", "session-a", "sub-2", "user-1");
        assertThat(stats.handleLeave("session-a", "sub-1")).isEqualTo("episode-7");
        assertThat(stats.getOnlineCount("episode-7")).isOne();
        assertThat(stats.handleLeave("session-a", "sub-1")).isNull();
        stats.renewLeases();
        assertThat(stats.getOnlineCount("episode-7")).isOne();
        stats.handleLeave("session-a", "sub-2");
        assertThat(stats.getOnlineCount("episode-7")).isZero();
    }

    @Test
    void disconnectUsesLocalMembershipsWhenReverseIndexWasLost() {
        stats.handleJoin("episode-7", "session-a", "sub-1", "user-1");
        REDIS.delete(REDIS.keys("{video-presence-v3}:session:*"));
        assertThat(stats.handleDisconnect("session-a")).containsExactly("episode-7");
        assertThat(stats.getOnlineCount("episode-7")).isZero();
        assertThat(REDIS.keys("{video-presence-v3}:user:*")).isEmpty();
    }

    @Test
    void nodeFailureExpiresOnlyItsMembersEvenWhenOthersKeepTheRoomAlive() throws Exception {
        var failedNode = new SocketStatsService(new RedisSocketPresenceStore(APPLICATION_REDIS, Duration.ofMillis(200)), sid -> true);
        failedNode.handleJoin("episode-7", "failed-node", "sub", "old-user");
        stats.handleJoin("episode-7", "live-node", "sub", "live-user");
        assertThat(stats.getOnlineCount("episode-7")).isEqualTo(2);
        Thread.sleep(250);
        stats.renewLeases();
        assertThat(stats.getOnlineCount("episode-7")).isOne();
        Thread.sleep(200);
        assertThat(REDIS.keys("{video-presence-v3}:user:*")).hasSize(1);
    }

    @Test
    void lostDisconnectEventIsRepairedFromTransportLivenessAndShutdownIsIdempotent() {
        var open = new java.util.concurrent.atomic.AtomicBoolean(true);
        var node = new SocketStatsService(new RedisSocketPresenceStore(APPLICATION_REDIS, Duration.ofSeconds(90)), sid -> open.get());
        node.handleJoin("episode-7", "closed-socket", "sub", "user");
        open.set(false);
        assertThat(node.renewLeases()).containsExactly("episode-7");
        assertThat(stats.getOnlineCount("episode-7")).isZero();
        node.close();
        node.close();
        assertThat(stats.handleDisconnect("closed-socket")).isEmpty();
    }

    @Test
    void abruptNodeLossCannotBeRevivedByALateSubscribeAfterDisconnect() {
        stats.handleJoin("room|1", "session|1", "sub|1", "user|1");
        stats.handleDisconnect("session|1");
        stats.handleJoin("room|1", "session|1", "sub|1", "user|1");
        stats.renewLeases();
        assertThat(stats.getOnlineCount("room|1")).isZero();
    }

    @Test
    void liveTransportsRebuildLostRedisDataButDoNotRevivePurgedMemberships() {
        stats.handleJoin("episode-7", "live", "sub", "user");
        REDIS.delete(REDIS.keys("{video-presence-v3}:*"));
        stats.renewLeases();
        assertThat(stats.getOnlineCount("episode-7")).isOne();
        new RedisSocketPresenceStore(APPLICATION_REDIS, Duration.ofSeconds(90)).purge("episode-7");
        stats.renewLeases();
        stats.renewLeases();
        assertThat(stats.getOnlineCount("episode-7")).isZero();
    }

    @Test
    void leaveSetsPurgedGuardAgainstInFlightRenewWhileLaterJoinSucceeds() {
        var store = new RedisSocketPresenceStore(APPLICATION_REDIS, Duration.ofSeconds(90));
        var subscription = new com.eypasoft.euframe.message.realtime.application.port.out.SocketPresencePort.Subscription(
                "episode-7", "session-a", "sub-1", "user-1");
        stats.handleJoin("episode-7", "session-a", "sub-1", "user-1");
        assertThat(stats.handleLeave("session-a", "sub-1")).isEqualTo("episode-7");

        // An in-flight renew snapshotted before handleLeave must be rejected and not revive the membership.
        assertThat(store.renew(List.of(subscription))).containsExactly(subscription);
        assertThat(stats.getOnlineCount("episode-7")).isZero();

        // A subsequent non-renewal join clears the purged guard and restores presence.
        stats.handleJoin("episode-7", "session-a", "sub-1", "user-1");
        assertThat(stats.getOnlineCount("episode-7")).isOne();
        stats.renewLeases();
        assertThat(stats.getOnlineCount("episode-7")).isOne();
    }

    @Test
    void getOnlineCountsBatchesRoomsAcrossChunkBoundaryWithApplicationPermissions() {
        List<String> rooms = new ArrayList<>();
        for (int i = 0; i < 260; i++) {
            String room = "episode:" + i;
            rooms.add(room);
            stats.handleJoin(room, "session-" + i, "sub-1", "user-" + i);
            if (i % 2 == 0) {
                stats.handleJoin(room, "session-extra-" + i, "sub-2", "user-extra-" + i);
            }
        }
        rooms.add("episode:empty");

        var counts = stats.getOnlineCounts(rooms);
        assertThat(counts).hasSize(261);
        for (int i = 0; i < 260; i++) {
            assertThat(counts.get("episode:" + i)).isEqualTo(i % 2 == 0 ? 2 : 1);
        }
        assertThat(counts.get("episode:empty")).isZero();
    }

    /** Use the deployed allowlist plus the release's incremental grants, never the test administrator. */
    private static LettuceConnectionFactory applicationConnectionFactory() {
        var rules = new ArrayList<>(List.of("SETUSER", "presence-fixture", "reset", "on", ">presence-fixture-password"));
        rules.addAll(List.of("""
                resetchannels ~euframe:cache:v1:* ~rate-limit:* ~jwt:blacklist:* ~jwt:user-cutoff:*
                ~video:room:* ~session:loc:* ~oauth:qq:state:* ~oauth:qq:ticket:*
                +@read +@write +@keyspace +@string +@set +@hash +@list +@sortedset
                +@scripting +@transaction +@connection -@dangerous +info
                """.strip().split("\\s+")));
        try {
            new ClassPathResource("redis/socket-presence-permissions.txt").getContentAsString(StandardCharsets.UTF_8)
                    .lines().map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .forEach(line -> rules.addAll(List.of(line.split("\\s+"))));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        try (var connection = CONNECTION_FACTORY.getConnection()) {
            connection.execute("ACL", rules.stream().map(rule -> rule.getBytes(StandardCharsets.UTF_8)).toArray(byte[][]::new));
        }
        RedisStandaloneConfiguration configuration = configuration();
        configuration.setUsername("presence-fixture");
        configuration.setPassword("presence-fixture-password");
        return connectionFactory(configuration);
    }

    private static RedisStandaloneConfiguration configuration() {
        return new RedisStandaloneConfiguration(RedisIntegrationServer.host(), RedisIntegrationServer.port());
    }

    private static LettuceConnectionFactory connectionFactory() {
        return connectionFactory(configuration());
    }

    private static LettuceConnectionFactory connectionFactory(RedisStandaloneConfiguration configuration) {
        LettuceConnectionFactory factory = new LettuceConnectionFactory(configuration);
        factory.afterPropertiesSet();
        return factory;
    }
}
