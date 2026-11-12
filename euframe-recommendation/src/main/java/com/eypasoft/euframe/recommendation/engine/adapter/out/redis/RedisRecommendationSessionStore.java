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
 * Redis 里的推荐会话，与近期的曝光、点击。
 *
 * <pre>
 *   euframe:cache:v1:recommendation:scoped-session:{userId}   → HASH(范围 → JSON 会话)  每份会话有效 30 分钟
 *   euframe:cache:v1:recommendation:exposure:{userId}  → ZSET(作品 id → 曝光时刻毫秒)        TTL 3 天，最多留最近 1000 部
 *   euframe:cache:v1:recommendation:click:{userId}     → ZSET(作品 id → 第一次点开的时刻毫秒)  同上
 * </pre>
 *
 * <p>放在 {@code euframe:cache:v1:} 命名空间下：都是丢了就重排（或少记几次指标）的缓存，而运维手册要求生产 Redis ACL
 * 放行的正是这个前缀（任务租约同理）。除 GET/SET 外还要用到有序集合命令，见 docs/OPERATIONS_RUNBOOK.md。</p>
 *
 * <p>会话值是 JSON：每部都带着推荐理由（哪一路、佐证 id），纯文本拼不下了。只用本类的两个记录类型读写，
 * 不带类型信息，也就没有反序列化白名单的问题。读到坏值（包括改版前的纯文本会话）当作没有，重排一份。</p>
 *
 * <p>曝光有两个用处：排序时给近期看过的降权，线上指标的曝光按人去重（第一次才算）。点击只为指标去重，
 * 而且只认近期曝光过的作品，所以条数不会超过曝光。</p>
 *
 * <p>他的输入（历史、不感兴趣、选的兴趣、点赞收藏关注）一变就删掉会话（{@link RecommendationCachePort}），
 * 曝光与点击留着：那是「最近给他看过、他点过什么」，与输入无关。</p>
 *
 * <p>与全站缓存同一个取向（见 EuframeApplication.CachingConfig）：Redis 出错只记告警、按「没有」处理——
 * 推荐退化为每次现排，首页照常能用，而不是整页报错。</p>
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
    record StoredSession(long seed, ContentRating rating, List<StoredArticle> articles, ContentScope scope, long expiresAt) {

        static StoredSession of(RecommendationSession session, long expiresAt) {
            return new StoredSession(session.seed(), session.rating(), session.articles().stream()
                    .map(article -> new StoredArticle(article.articleId(), article.reason().channel(),
                            article.reason().evidenceId()))
                    .toList(), session.scope(), expiresAt);
        }

        Optional<RecommendationSession> toSession() {
            if (rating == null || articles == null
                    || articles.stream().anyMatch(article -> article == null || article.channel() == null)) {
                return Optional.empty();
            }
            return Optional.of(new RecommendationSession(seed, rating, articles.stream()
                    .map(article -> new RecommendedArticle(article.id(),
                            new RecommendationReason(article.channel(), article.evidence())))
                    .toList(), scope == null ? ContentScope.ALL : scope));
        }
    }

    record StoredArticle(long id, RecallChannel channel, Long evidence) { }
}
