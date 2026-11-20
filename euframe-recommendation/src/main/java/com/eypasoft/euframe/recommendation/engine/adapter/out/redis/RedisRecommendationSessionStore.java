package com.eypasoft.euframe.recommendation.engine.adapter.out.redis;

import com.eypasoft.euframe.content.application.query.ContentScope;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.recommendation.engine.application.port.out.RecommendationSessionStore;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendationReason;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendationSession;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendedArticle;
import com.eypasoft.euframe.recommendation.shared.application.port.out.RecommendationCachePort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisZSetCommands;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 推荐会话及曝光、点击记录的 Redis 适配器。
 *
 * <p>会话按用户与内容范围存入哈希，使用有界的数量和独立有效期；曝光与点击存入有序集合，
 * 用于近期降权和指标去重。缓存均位于 {@code euframe:cache:v1:recommendation:} 命名空间。</p>
 *
 * <p>JSON 仅反序列化为本类声明的记录类型。缓存缺失、格式无效或 Redis 不可用时重新计算推荐。
 * {@link RecommendationCachePort} 失效会话时保留曝光和点击记录。</p>
 */
@Component
public class RedisRecommendationSessionStore implements RecommendationSessionStore, RecommendationCachePort {
    private static final Logger log = LoggerFactory.getLogger(RedisRecommendationSessionStore.class);
    static final Duration SESSION_TTL = Duration.ofMinutes(30);
    static final Duration EXPOSURE_WINDOW = Duration.ofDays(3);
    static final int MAX_EXPOSED = 1000;
    static final String SESSION_KEY = "euframe:cache:v1:recommendation:scoped-session:";
    static final String EXPOSURE_KEY = "euframe:cache:v1:recommendation:exposure:";
    static final String CLICK_KEY = "euframe:cache:v1:recommendation:click:";
    static final int MAX_SCOPES = 64;
    private static final DefaultRedisScript<Long> SAVE_SESSION = new DefaultRedisScript<>("""
            if redis.call('HEXISTS', KEYS[1], ARGV[1]) == 0 and redis.call('HLEN', KEYS[1]) >= tonumber(ARGV[4]) then
                return 0
            end
            redis.call('HSET', KEYS[1], ARGV[1], ARGV[2])
            redis.call('EXPIRE', KEYS[1], ARGV[3])
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final BusinessClock clock;

    public RedisRecommendationSessionStore(StringRedisTemplate redis, ObjectMapper json, BusinessClock clock) {
        this.redis = redis;
        this.json = json;
        this.clock = clock;
    }

    @Override
    public Optional<RecommendationSession> find(long userId, ContentScope scope) {
        try {
            return Optional.ofNullable((String) redis.opsForHash().get(SESSION_KEY + userId, scope.key())).flatMap(this::parse);
        } catch (DataAccessException exception) {
            warn("read session", exception);
            return Optional.empty();
        }
    }

    @Override
    public void save(long userId, RecommendationSession session) {
        String value;
        try {
            value = json.writeValueAsString(StoredSession.of(session, clock.now().plus(SESSION_TTL).toEpochMilli()));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Recommendation session is not serializable", exception);
        }
        try {
            // 原子限制每个账号的缓存范围数，达到上限时保留已有会话。
            redis.execute(SAVE_SESSION, List.of(SESSION_KEY + userId), session.scope().key(), value,
                    Long.toString(SESSION_TTL.toSeconds()), Integer.toString(MAX_SCOPES));
        } catch (DataAccessException exception) {
            warn("write session", exception);
        }
    }

    @Override
    public Set<Long> recentlyExposed(long userId) {
        double since = clock.now().minus(EXPOSURE_WINDOW).toEpochMilli();
        Set<String> members;
        try {
            members = redis.opsForZSet().rangeByScore(EXPOSURE_KEY + userId, since, Double.POSITIVE_INFINITY);
        } catch (DataAccessException exception) {
            warn("read exposure", exception);
            return Set.of();
        }
        if (members == null || members.isEmpty()) return Set.of();
        Set<Long> exposed = new HashSet<>();
        for (String member : members) {
            try {
                exposed.add(Long.parseLong(member));
            } catch (NumberFormatException ignored) {
                // 不是本模块写的值，跳过
            }
        }
        return exposed;
    }

    /** 一次管线：记下这批的曝光时刻，再修剪、续期（{@link #keepRecent}）。ZADD 的回执说明哪些是新加的。 */
    @Override
    public Set<Long> markExposed(long userId, Collection<Long> articleIds) {
        if (articleIds.isEmpty()) return Set.of();
        List<Long> ids = List.copyOf(articleIds);
        byte[] key = key(EXPOSURE_KEY, userId);
        long now = clock.now().toEpochMilli();
        List<Object> added;
        try {
            added = redis.executePipelined((RedisCallback<Object>) connection -> {
                for (long articleId : ids) connection.zSetCommands().zAdd(key, now, member(articleId));
                keepRecent(connection, key, now);
                return null;
            });
        } catch (DataAccessException exception) {
            warn("write exposure", exception);
            return Set.of();
        }
        Set<Long> firstShown = new HashSet<>();
        for (int index = 0; index < ids.size(); index++) {
            if (Boolean.TRUE.equals(added.get(index))) firstShown.add(ids.get(index));
        }
        return firstShown;
    }

    /** 先查它在不在近期曝光里，再 ZADD NX（已点过的不刷新时刻，窗口从第一次点开算）。 */
    @Override
    public boolean markClicked(long userId, long articleId) {
        long now = clock.now().toEpochMilli();
        try {
            Double exposedAt = redis.opsForZSet().score(EXPOSURE_KEY + userId, Long.toString(articleId));
            if (exposedAt == null || exposedAt < now - EXPOSURE_WINDOW.toMillis()) return false;
            byte[] key = key(CLICK_KEY, userId);
            List<Object> added = redis.executePipelined((RedisCallback<Object>) connection -> {
                connection.zSetCommands().zAdd(key, now, member(articleId), RedisZSetCommands.ZAddArgs.ifNotExists());
                keepRecent(connection, key, now);
                return null;
            });
            return Boolean.TRUE.equals(added.getFirst());
        } catch (DataAccessException exception) {
            warn("write click", exception);
            return false;
        }
    }

    /** 在事务里调用时登记到提交之后再删；回滚就不删——输入没变，旧会话仍然有效。 */
    @Override
    public void evict(long userId) {
        Runnable delete = () -> {
            try {
                redis.delete(SESSION_KEY + userId);
            } catch (DataAccessException exception) {
                warn("evict session", exception);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    delete.run();
                }
            });
        } else {
            delete.run();
        }
    }

    Optional<RecommendationSession> parse(String value) {
        try {
            StoredSession stored = json.readValue(value, StoredSession.class);
            // 哈希续期不能延长其他分区会话的有效期。
            if (stored == null || stored.expiresAt() <= clock.now().toEpochMilli()) return Optional.empty();
            return stored.toSession();
        } catch (JsonProcessingException exception) {
            return Optional.empty();
        }
    }

    /** 删掉窗口外的、只留最近 MAX_EXPOSED 部、续期：曝光与点击两个有序集合同一套。 */
    private static void keepRecent(RedisConnection connection, byte[] key, long now) {
        connection.zSetCommands().zRemRangeByScore(key, Double.NEGATIVE_INFINITY, now - EXPOSURE_WINDOW.toMillis());
        connection.zSetCommands().zRemRange(key, 0, -(MAX_EXPOSED + 1));
        connection.keyCommands().expire(key, EXPOSURE_WINDOW.toSeconds());
    }

    private static byte[] key(String prefix, long userId) {
        return (prefix + userId).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] member(long articleId) {
        return Long.toString(articleId).getBytes(StandardCharsets.UTF_8);
    }

    private static void warn(String operation, DataAccessException exception) {
        log.warn("Recommendation session store {} failed, serving without it: {}", operation, exception.getMessage());
    }

    /** 会话在 Redis 里的样子。佐证只存 id，名字出页时现查（见 RecommendationReasons）。 */
    record StoredSession(long seed, ContentRating rating, List<StoredArticle> articles, ContentScope scope, long expiresAt, String batchId) {

        static StoredSession of(RecommendationSession session, long expiresAt) {
            return new StoredSession(session.seed(), session.rating(), session.articles().stream()
                    .map(article -> new StoredArticle(article.articleId(), article.reason().channel(),
                            article.reason().evidenceId()))
                    .toList(), session.scope(), expiresAt, session.batchId());
        }

        Optional<RecommendationSession> toSession() {
            if (rating == null || articles == null || batchId == null
                    || articles.stream().anyMatch(article -> article == null || article.channel() == null)) {
                return Optional.empty();
            }
            return Optional.of(new RecommendationSession(seed, rating, articles.stream()
                    .map(article -> new RecommendedArticle(article.id(),
                            new RecommendationReason(article.channel(), article.evidence())))
                    .toList(), scope == null ? ContentScope.ALL : scope, batchId));
        }
    }

    record StoredArticle(long id, RecallChannel channel, Long evidence) { }
}
