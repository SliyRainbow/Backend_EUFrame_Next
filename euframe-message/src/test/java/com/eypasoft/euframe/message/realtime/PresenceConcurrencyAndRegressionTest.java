package com.eypasoft.euframe.message.realtime;

import com.eypasoft.euframe.message.realtime.application.SocketStatsService;
import com.eypasoft.euframe.message.realtime.application.port.out.SocketPresencePort;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.messaging.SessionSubscribeEvent;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.security.Principal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PresenceConcurrencyAndRegressionTest {

    @Test
    void concurrentJoinsDoNotWaitForRenewLeasesAndRefreshBatches500Rooms() throws Exception {
        CountDownLatch renewEntered = new CountDownLatch(1);
        AtomicInteger singleCountCalls = new AtomicInteger();
        AtomicInteger batchCountCalls = new AtomicInteger();

        SocketPresencePort stub = new SocketPresencePort() {
            @Override
            public boolean join(Subscription subscription) {
                return true;
            }

            @Override
            public String leave(String sessionId, String subscriptionId, Subscription known) {
                return known == null ? null : known.room();
            }

            @Override
            public Set<String> disconnect(String sessionId, Collection<Subscription> known) {
                return Set.of();
            }

            @Override
            public Collection<Subscription> renew(Collection<Subscription> subscriptions) {
                renewEntered.countDown();
                sleep(100);
                return List.of();
            }

            @Override
            public int count(String room) {
                singleCountCalls.incrementAndGet();
                sleep(100);
                return 1;
            }

            @Override
            public Map<String, Integer> countBatch(Collection<String> rooms) {
                batchCountCalls.incrementAndGet();
                sleep(100);
                Map<String, Integer> counts = new LinkedHashMap<>(rooms.size());
                for (String room : rooms) {
                    counts.put(room, 1);
                }
                return counts;
            }

            @Override
            public void purge(String room) {
            }
        };

        SocketStatsService stats = new SocketStatsService(stub, sid -> true);
        for (int i = 0; i < 500; i++) {
            stats.handleJoin("episode:" + i, "seed-session-" + i, "sub-" + i, "user-" + i);
        }

        ExecutorService pool = Executors.newFixedThreadPool(51);
        try {
            Future<Set<String>> renewFuture = pool.submit(stats::renewLeases);
            assertThat(renewEntered.await(5, TimeUnit.SECONDS)).isTrue();

            List<Long> latenciesMs = Collections.synchronizedList(new ArrayList<>());
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> joinFutures = new ArrayList<>();
            for (int i = 0; i < 50; i++) {
                final int idx = i;
                joinFutures.add(pool.submit(() -> {
                    try {
                        start.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    long t0 = System.nanoTime();
                    stats.handleJoin("episode:999", "join-session-" + idx, "sub-" + idx, "join-user-" + idx);
                    latenciesMs.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0));
                }));
            }
            start.countDown();
            for (Future<?> f : joinFutures) {
                f.get(5, TimeUnit.SECONDS);
            }
            renewFuture.get(5, TimeUnit.SECONDS);

            Collections.sort(latenciesMs);
            long p95 = latenciesMs.get((int) Math.ceil(latenciesMs.size() * 0.95) - 1);
            System.out.println("POSTFIX_HANDLE_JOIN_P95_MS=" + p95);
            assertThat(p95).isLessThan(50L);
        } finally {
            pool.shutdownNow();
        }

        SocketStatsService stats500 = new SocketStatsService(stub, sid -> true);
        for (int i = 0; i < 500; i++) {
            stats500.handleJoin("episode:" + i, "s-" + i, "sub-" + i, "u-" + i);
        }
        singleCountCalls.set(0);
        batchCountCalls.set(0);
        VideoEpisodeWatchStatsListener listener = new VideoEpisodeWatchStatsListener(stats500, mock(SimpMessagingTemplate.class));
        long t0 = System.nanoTime();
        listener.refreshPresence();
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        System.out.println("POSTFIX_REFRESH_500_ROOMS_ELAPSED_MS=" + elapsedMs);
        System.out.println("POSTFIX_REFRESH_500_ROOMS_BATCH_COUNT_CALLS=" + batchCountCalls.get());
        System.out.println("POSTFIX_REFRESH_500_ROOMS_SINGLE_COUNT_CALLS=" + singleCountCalls.get());

        assertThat(singleCountCalls.get()).isZero();
        assertThat(batchCountCalls.get()).isEqualTo(2);
        assertThat(elapsedMs).isLessThan(2000L);
    }

    @Test
    void socketStatsServiceHasNoSynchronizedMethods() {
        for (Method method : SocketStatsService.class.getDeclaredMethods()) {
            assertThat(Modifier.isSynchronized(method.getModifiers()))
                    .as("Method %s must not be synchronized", method.getName())
                    .isFalse();
        }
    }

    @Test
    void publishDoesNotHoldLastBroadcastComputeLockAcrossRedisOrStompIo() throws Exception {
        SocketStatsService stats = mock(SocketStatsService.class);
        SimpMessagingTemplate messaging = mock(SimpMessagingTemplate.class);
        VideoEpisodeWatchStatsListener listener = new VideoEpisodeWatchStatsListener(stats, messaging);

        CountDownLatch firstSendEntered = new CountDownLatch(1);
        CountDownLatch releaseFirstSend = new CountDownLatch(1);
        CountDownLatch secondSendEntered = new CountDownLatch(1);
        AtomicInteger sendCalls = new AtomicInteger();

        when(stats.getOnlineCount("episode:42")).thenReturn(1, 2);
        doAnswer(invocation -> {
            int call = sendCalls.incrementAndGet();
            if (call == 1) {
                firstSendEntered.countDown();
                releaseFirstSend.await(5, TimeUnit.SECONDS);
            } else {
                secondSendEntered.countDown();
            }
            return null;
        }).when(messaging).convertAndSend(anyString(), any(Object.class));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = pool.submit(() -> listener.onSubscribe(subscribeEvent("episode:42", "s1", "sub1", "u1")));
            assertThat(firstSendEntered.await(5, TimeUnit.SECONDS)).isTrue();

            Future<?> second = pool.submit(() -> listener.onSubscribe(subscribeEvent("episode:42", "s2", "sub2", "u2")));
            // If convertAndSend were inside lastBroadcast.compute, the second subscribe on the same room
            // would block on the ConcurrentHashMap bin lock and never reach convertAndSend.
            assertThat(secondSendEntered.await(2, TimeUnit.SECONDS)).isTrue();
            second.get(2, TimeUnit.SECONDS);

            releaseFirstSend.countDown();
            first.get(2, TimeUnit.SECONDS);
        } finally {
            releaseFirstSend.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void refreshPresenceUsesDedicatedSchedulerAndDoesNotDelaySharedScheduler() throws Exception {
        Method refreshMethod = VideoEpisodeWatchStatsListener.class.getMethod("refreshPresence");
        Scheduled scheduled = refreshMethod.getAnnotation(Scheduled.class);
        assertThat(scheduled).isNotNull();
        assertThat(scheduled.scheduler()).isEqualTo("presenceRefreshScheduler");
        assertThat(scheduled.fixedDelayString()).isEqualTo("${app.websocket.presence-renew-ms:15000}");

        PresenceSchedulingConfiguration config = new PresenceSchedulingConfiguration();
        ThreadPoolTaskScheduler presenceScheduler = config.presenceRefreshScheduler();
        ThreadPoolTaskScheduler sharedScheduler = new ThreadPoolTaskScheduler();
        sharedScheduler.setPoolSize(1);
        sharedScheduler.setThreadNamePrefix("euframe-scheduler-");
        presenceScheduler.initialize();
        sharedScheduler.initialize();
        try {
            assertThat(presenceScheduler.getScheduledThreadPoolExecutor().getCorePoolSize()).isEqualTo(1);
            assertThat(presenceScheduler.getThreadNamePrefix()).isEqualTo("euframe-presence-");

            CountDownLatch presenceBlocked = new CountDownLatch(1);
            CountDownLatch releasePresence = new CountDownLatch(1);
            CountDownLatch otherJobDone = new CountDownLatch(1);

            presenceScheduler.schedule(() -> {
                presenceBlocked.countDown();
                try {
                    releasePresence.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, Instant.now());

            assertThat(presenceBlocked.await(2, TimeUnit.SECONDS)).isTrue();

            long t0 = System.nanoTime();
            sharedScheduler.schedule(otherJobDone::countDown, Instant.now());
            assertThat(otherJobDone.await(1, TimeUnit.SECONDS)).isTrue();
            long delayMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
            assertThat(delayMs).isLessThan(500L);

            releasePresence.countDown();
        } finally {
            presenceScheduler.shutdown();
            sharedScheduler.shutdown();
        }
    }

    private static SessionSubscribeEvent subscribeEvent(String room, String sessionId, String subId, String user) {
        String episodeId = room.substring("episode:".length());
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination("/topic/video-episode.stats." + episodeId);
        accessor.setSessionId(sessionId);
        accessor.setSubscriptionId(subId);
        accessor.setUser((Principal) () -> user);
        Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        return new SessionSubscribeEvent(new Object(), message);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
