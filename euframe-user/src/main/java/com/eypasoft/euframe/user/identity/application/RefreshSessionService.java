package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiBusinessCode;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.AuthSession;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.AuthSessionRepository;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;

/**
 * 刷新令牌会话生命周期（B6）：签发、轮换、重用检测与家族撤销。
 *
 * <p>刷新令牌形态为「selector.verifier」两段 base64url：
 * selector 是数据库查询键（可用普通索引定位），verifier 只以 SHA-256 落库，
 * 整库泄露也无法重放刷新请求（selector 查到行、verifier 对不上哈希即拒绝）。</p>
 *
 * <p>轮换语义：每个 refresh token 只能用一次。轮换时本行标记 rotatedAt/replacedById
 * 并写入后继行；若已被轮换的令牌再次出现，说明令牌被复制（合法客户端与盗用者各持一份），
 * 此刻撤销整个 family——两条链最终都失效，用户被引导重新登录。这是有状态的
 * refresh-token rotation 标准盗用响应。</p>
 */
@Slf4j
@Service
public class RefreshSessionService {

    /** 见 {@link ApiBusinessCode#ACCESS_EXPIRED}：HTTP 仍 401，前端据 code 走刷新流程。 */
    public static final int ACCESS_EXPIRED_CODE = ApiBusinessCode.ACCESS_EXPIRED;
    /** 见 {@link ApiBusinessCode#REFRESH_REJECTED}：客户端必须丢弃会话重新登录。 */
    public static final int REFRESH_REJECTED_CODE = ApiBusinessCode.REFRESH_REJECTED;

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final int SELECTOR_BYTES = 32;   // 43 字符 base64url
    private static final int VERIFIER_BYTES = 32;

    private final AuthSessionRepository sessions;
    private final UserRepository users;
    private final ScheduledTaskRunner taskLock;
    private final Duration refreshLifetime;

    public RefreshSessionService(
            AuthSessionRepository sessions,
            UserRepository users,
            ScheduledTaskRunner taskLock,
            @Value("${app.auth.refresh-lifetime-days:30}") long refreshLifetimeDays
    ) {
        this.sessions = sessions;
        this.users = users;
        this.taskLock = taskLock;
        this.refreshLifetime = Duration.ofDays(Math.max(1, refreshLifetimeDays));
    }

    /** 登录/绑定成功后开一个新会话 family，返回交给控制器的完整登录产物。 */
    @Transactional
    public IssuedSession openSession(long userId, long tokenVersion) {
        // family_id 与主键同源取号（auth_session_id_seq）：登录时刻一次性分配，
        // 后续轮换行全部继承这个值；同族即可整体撤销。
        return openSessionInternal(userId, tokenVersion, Instant.now(), sessions.nextFamilyId());
    }

    /**
     * 用旧刷新令牌换取新 access + 新刷新令牌（一次性轮换）。
     *
     * <p>noRollbackFor：盗用分支先撤销 family 再抛拒绝——拒绝是业务结果而非数据
     * 一致性错误，已写入的撤销必须随本事务提交（若让异常回滚，撤销会被一起
     * 卷掉，盗用者反而保住会话）。其余拒绝分支没有写入，提交无副作用。</p>
     *
     * @throws BusinessException REFRESH_REJECTED_CODE 无效、已过期、verifier 不匹配、
     *                           用户 token_version 已前进，或检测到旧令牌重用（family 已撤销）
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public RotatedSession rotate(String presentedToken) {
        Instant now = Instant.now();
        String[] parts = split(presentedToken);
        // Lock the account before any session row: refresh, reuse and logout on
        // different members of one family must not race an INSERT against revocation.
        long userId = sessions.findOwnerIdBySelector(parts[0]).orElseThrow(() -> rejected("刷新令牌无效"));
        var user = users.findByIdForUpdate(userId).orElseThrow(() -> rejected("登录状态已失效，请重新登录"));
        if (!Integer.valueOf(1).equals(user.getStatus())) throw rejected("登录状态已失效，请重新登录");
        long currentTokenVersion = user.getTokenVersion() == null ? 0 : user.getTokenVersion();
        AuthSession session = sessions.findBySelectorForUpdate(parts[0])
                .orElseThrow(() -> rejected("刷新令牌无效"));
        if (session.getRotatedAt() != null) {
            // 已轮换令牌再次出现 = 令牌被复制。撤销整族，两条派生链全部作废；
            // 本事务提交（见 noRollbackFor 注释），撤销对后续请求立即生效。
            sessions.revokeFamily(session.getUserId(), session.getFamilyId(), now);
            log.warn("Refresh token reuse detected; family revoked userId={} familyId={}",
                    session.getUserId(), session.getFamilyId());
            throw rejected("登录状态已失效，请重新登录");
        }
        if (session.getRevokedAt() != null || !session.getExpiresAt().isAfter(now)) {
            throw rejected("登录状态已失效，请重新登录");
        }
        if (!matchesVerifier(parts[1], session)) {
            // selector 命中但 verifier 不匹配：按盗用处理，宁可误伤也不放过。
            sessions.revokeFamily(session.getUserId(), session.getFamilyId(), now);
            log.warn("Refresh verifier mismatch; family revoked userId={}", session.getUserId());
            throw rejected("登录状态已失效，请重新登录");
        }
        if (session.getTokenVersion() != currentTokenVersion) {
            // 改密/封禁后 token_version 前进，旧会话的刷新资格同步终止。
            throw rejected("凭证已更新，请重新登录");
        }

        IssuedSession next = openSessionInternal(session.getUserId(), currentTokenVersion, now,
                session.getFamilyId());
        session.setRotatedAt(now);
        session.setReplacedById(next.sessionId());
        sessions.save(session);
        return new RotatedSession(session.getUserId(), currentTokenVersion, next);
    }

    /** logout：撤销整个 family（不是单条 jti），多端同族会话一并失效。 */
    @Transactional
    public void revokeByRefreshToken(String presentedToken) {
        String[] parts = splitOrNull(presentedToken);
        if (parts == null) return;
        Long userId = sessions.findOwnerIdBySelector(parts[0]).orElse(null);
        if (userId == null || users.findByIdForUpdate(userId).isEmpty()) return;
        sessions.findBySelectorForUpdate(parts[0]).filter(session -> matchesVerifier(parts[1], session))
                .ifPresent(session -> sessions.revokeFamily(session.getUserId(), session.getFamilyId(), Instant.now()));
    }

    /** Logout with a verified access principal also works when the refresh cookie is missing. */
    @Transactional
    public void revokeByAccessSession(long userId, long sessionId) {
        if (users.findByIdForUpdate(userId).isEmpty()) return;
        sessions.findById(sessionId).filter(session -> session.getUserId() == userId)
                .ifPresent(session -> sessions.revokeFamily(userId, session.getFamilyId(), Instant.now()));
    }

    /** 管理端强制下线/改密场景：撤销该用户全部打开的会话 family。 */
    @Transactional
    public void revokeAllForUser(long userId) {
        if (users.findByIdForUpdate(userId).isEmpty()) return;
        sessions.revokeAllForUser(userId, Instant.now());
    }

    /**
     * 过期后保留一个刷新寿命加一天，再按链首批量清理。每批独立事务，
     * 单次最多 10,000 行；不因从未刷新而永久保留登录记录。
     */
    @Scheduled(cron = "${app.auth.session-cleanup-cron:0 17 4 * * *}")
    public void cleanupExpired() {
        taskLock.tryRun("auth:session-cleanup", Duration.ofMinutes(10), this::cleanupBatch);
    }

    private void cleanupBatch() {
        Instant cutoff = Instant.now().minus(refreshLifetime).minus(Duration.ofDays(1));
        int removed = 0;
        for (int batch = 0; batch < 10; batch++) {
            int count = sessions.deleteExpiredBatch(cutoff, 1000);
            removed += count;
            if (count == 0) break;
        }
        if (removed > 0) log.info("Cleaned {} rotated auth sessions", removed);
    }

    private IssuedSession openSessionInternal(long userId, long tokenVersion, Instant now, Long familyId) {
        String selector = randomToken(SELECTOR_BYTES);
        String verifier = randomToken(VERIFIER_BYTES);
        AuthSession session = new AuthSession();
        session.setUserId(userId);
        // family_id 在插入前已知（登录取号或轮换继承），一次 insert 即满足 NOT NULL。
        session.setFamilyId(familyId);
        session.setRefreshSelector(selector);
        session.setRefreshVerifierHash(sha256Hex(verifier));
        session.setTokenVersion(tokenVersion);
        session.setIssuedAt(now);
        session.setExpiresAt(now.plus(refreshLifetime));
        sessions.saveAndFlush(session);
        return new IssuedSession(session.getId(), selector, verifier, session.getExpiresAt());
    }

    private static BusinessException rejected(String message) {
        return new BusinessException(REFRESH_REJECTED_CODE, message);
    }

    private static String[] split(String token) {
        String[] parts = splitOrNull(token);
        if (parts == null) throw rejected("刷新令牌无效");
        return parts;
    }

    private static String[] splitOrNull(String token) {
        if (token == null || token.length() > 129) return null;
        int dot = token.indexOf('.');
        if (dot <= 0 || dot == token.length() - 1) return null;
        return new String[]{token.substring(0, dot), token.substring(dot + 1)};
    }

    private static boolean matchesVerifier(String verifier, AuthSession session) {
        return MessageDigest.isEqual(sha256Hex(verifier).getBytes(StandardCharsets.US_ASCII),
                session.getRefreshVerifierHash().getBytes(StandardCharsets.US_ASCII));
    }

    private static String randomToken(int bytes) {
        byte[] buffer = new byte[bytes];
        RANDOM.nextBytes(buffer);
        return URL_ENCODER.encodeToString(buffer);
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    /** 控制器写入刷新 cookie 的材料；verifier 不落任何日志。 */
    public record IssuedSession(long sessionId, String selector, String verifier, Instant expiresAt) {
        public String cookieValue() {
            return selector + "." + verifier;
        }
    }

    public record RotatedSession(long userId, long tokenVersion, IssuedSession next) {
    }
}
