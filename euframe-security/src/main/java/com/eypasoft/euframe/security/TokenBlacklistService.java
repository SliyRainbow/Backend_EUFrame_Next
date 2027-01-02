package com.eypasoft.euframe.security;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * JWT 黑名单：把已 logout 的 token 标记为吊销。
 *
 * 设计取舍：
 * - 用 jti（每个 token 生成时分配的唯一 UUID）作为 redis key，省得存整段 JWT 字符串
 * - TTL 设到 token 自然过期那一刻——token 过期后无论黑名单在不在都会被验签拒绝
 * - 不引入 token 续签 / 刷新——保留给后续真有需求时再加
 *
 * 没用 ConcurrentHashMap 这类纯内存方案：服务重启会"取消吊销"，等于给攻击者一个窗口。
 * Redis 已经在跑，几乎零成本。
 */
@Component
public class TokenBlacklistService {

    private static final Logger log = LoggerFactory.getLogger(TokenBlacklistService.class);
    private static final String KEY_PREFIX = "jwt:blacklist:";
    private static final String USER_CUTOFF_PREFIX = "jwt:user-cutoff:";

    private final StringRedisTemplate redisTemplate;

    public TokenBlacklistService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /**
     * 把 jti 加入黑名单。
     * @param jti           token 的 jti claim
     * @param expirationMs  原 token 的 exp（毫秒时间戳），用来计算 TTL
     */
    public void revoke(String jti, long expirationMs) {
        if (jti == null || jti.isBlank()) return;
        long ttlMs = expirationMs - System.currentTimeMillis();
        if (ttlMs <= 0) return;  // 已经过期，没必要存
        redisTemplate.opsForValue().set(KEY_PREFIX + jti, "1", ttlMs, TimeUnit.MILLISECONDS);
    }

    /**
     * 检查 jti 是否在黑名单。
     * 调用方在 Filter 里早早判定，避免给已 logout 的 token 任何路径。
     */
    public boolean isRevoked(String jti) {
        if (jti == null || jti.isBlank()) return false;
        return Boolean.TRUE.equals(redisTemplate.hasKey(KEY_PREFIX + jti));
    }

    /**
     * 吊销用户在截止时间之前签发的访问令牌。
     *
     * <p>按用户保存签发时间截止值，覆盖多端旧令牌；记录有效期使用调用方提供的令牌最长寿命。</p>
     *
     * @param userId          要吊销 token 的用户
     * @param maxTokenLifeMs  token 最长有效期（毫秒），用来设 TTL
     */
    public void revokeUserBefore(Long userId, long maxTokenLifeMs) {
        if (userId == null) return;
        long now = System.currentTimeMillis();
        long ttlMs = Math.max(maxTokenLifeMs, 60_000L);
        redisTemplate.opsForValue().set(
                USER_CUTOFF_PREFIX + userId,
                String.valueOf(now),
                ttlMs,
                TimeUnit.MILLISECONDS
        );
    }

    /**
     * 检查某用户的某条 token 是否因 user-level cutoff 被吊销。
     *
     * 按秒比较：JWT 的 iat 只精确到秒，cutoff 却记到毫秒。改密后同一秒内重新登录拿到的新 token，
     * iat 截断后会比 cutoff 小，按毫秒比就会被当成旧 token 拒掉。按秒比的代价是同一秒里、
     * 改密前签发的旧 token 也过得了这道闸——改密和封禁都会前进 token_version，它们过不了会话校验。
     *
     * @param userId  token 的 userId claim
     * @param iatMs   token 的 iat 毫秒时间戳
     * @return        true 表示该 token 已被吊销，filter 应拒绝
     */
    public boolean isUserTokenRevoked(Long userId, long iatMs) {
        if (userId == null || iatMs <= 0) return false;
        String cutoff = redisTemplate.opsForValue().get(USER_CUTOFF_PREFIX + userId);
        return isBeforeUserCutoff(userId, iatMs, cutoff);
    }

    /**
     * 合并检查单条 jti 黑名单与用户级 cutoff，在两个输入都存在时只发一次 Redis MGET。
     *
     * @param jti     token 的 jti claim
     * @param userId  token 的 userId claim
     * @param iatMs   token 的 iat 毫秒时间戳
     * @return        true 表示该 token 已被吊销，filter 应拒绝
     */
    public boolean isTokenRevoked(String jti, Long userId, long iatMs) {
        boolean hasJti = jti != null && !jti.isBlank();
        boolean hasUserCutoff = userId != null && iatMs > 0;
        if (hasJti && hasUserCutoff) {
            List<String> values = redisTemplate.opsForValue()
                    .multiGet(List.of(KEY_PREFIX + jti, USER_CUTOFF_PREFIX + userId));
            if (values == null || values.size() < 2) {
                log.error("JWT revocation multiGet returned unexpected result; failing closed userId={}", userId);
                return true;
            }
            if (values.get(0) != null) return true;
            return isBeforeUserCutoff(userId, iatMs, values.get(1));
        }
        if (hasJti) return isRevoked(jti);
        if (hasUserCutoff) return isUserTokenRevoked(userId, iatMs);
        return false;
    }

    private boolean isBeforeUserCutoff(Long userId, long iatMs, String cutoff) {
        if (cutoff == null) return false;
        try {
            return iatMs / 1000 < Long.parseLong(cutoff) / 1000;
        } catch (NumberFormatException e) {
            // A malformed cutoff means the revocation state cannot be trusted. Fail closed:
            // the caller leaves the request anonymous until an operator repairs the key.
            log.error("JWT user cutoff is malformed; rejecting user authentication userId={}", userId);
            return true;
        }
    }
}
