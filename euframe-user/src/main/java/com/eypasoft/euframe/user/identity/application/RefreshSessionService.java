package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.user.identity.domain.SessionChannel;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.exception.FailureReason;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.user.identity.application.port.in.RefreshSessionUseCase;
import com.eypasoft.euframe.user.identity.application.port.out.IdentityAccountPersistencePort;
import com.eypasoft.euframe.user.identity.application.port.out.RefreshSessionPersistencePort;
import com.eypasoft.euframe.user.identity.domain.RefreshSession;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 刷新会话的签发、单次轮换、重用检测及会话族撤销。
 *
 * <p>令牌由 selector 与 verifier 组成，数据库仅保存 verifier 的摘要。
 * 已轮换令牌再次使用时撤销整个会话族；账号锁先于会话锁，撤销结果必须提交。</p>
 */
@Slf4j
@Service
public class RefreshSessionService implements RefreshSessionUseCase {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final int SELECTOR_BYTES = 32;   // 43 字符 base64url
    private static final int VERIFIER_BYTES = 32;

    private final RefreshSessionPersistencePort sessions;
    private final IdentityAccountPersistencePort users;
    private final ScheduledTaskRunner taskLock;
    private final Duration refreshLifetime;

    public RefreshSessionService(
            RefreshSessionPersistencePort sessions,
            IdentityAccountPersistencePort users,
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
    @Override
    public IssuedSession openSession(long userId, long tokenVersion) {
        // family_id 与主键同源取号（auth_session_id_seq）：登录时刻一次性分配，
        // 后续轮换行全部继承这个值；同族即可整体撤销。
        return openSession(userId, tokenVersion, SessionChannel.WEB);
    }

    @Override
    @Transactional
    public IssuedSession openSession(long userId, long tokenVersion, SessionChannel channel) {
        return openSessionInternal(userId, tokenVersion, Instant.now(), sessions.nextFamilyId(), channel);
    }

    /**
     * 用旧刷新令牌换取新 access + 新刷新令牌（一次性轮换）。
     *
     * <p>noRollbackFor：盗用分支先撤销 family 再抛拒绝——拒绝是业务结果而非数据
     * 一致性错误，已写入的撤销必须随本事务提交（若让异常回滚，撤销会被一起
     * 卷掉，盗用者反而保住会话）。其余拒绝分支没有写入，提交无副作用。</p>
     *
     * @throws BusinessException 无效、已过期、verifier 不匹配、
     *                           用户 token_version 已前进，或检测到旧令牌重用（family 已撤销）
     */
    @Transactional(noRollbackFor = BusinessException.class)
    @Override
    public RotatedSession rotate(String presentedToken) {
        return rotate(presentedToken, SessionChannel.WEB);
    }

    @Override
    @Transactional(noRollbackFor = BusinessException.class)
    public RotatedSession rotate(String presentedToken, SessionChannel channel) {
        Instant now = Instant.now();
        String[] parts = split(presentedToken);
        // Lock the account before any session row: refresh, reuse and logout on
        // different members of one family must not race an INSERT against revocation.
        long userId = sessions.findOwnerIdBySelector(parts[0]).orElseThrow(() -> rejected("刷新令牌无效"));
        var user = users.lockById(userId).orElseThrow(() -> rejected("登录状态已失效，请重新登录"));
        if (!Integer.valueOf(1).equals(user.getStatus())) throw rejected("登录状态已失效，请重新登录");
        long currentTokenVersion = user.getTokenVersion() == null ? 0 : user.getTokenVersion();
        RefreshSession session = sessions.findBySelectorForUpdate(parts[0])
                .orElseThrow(() -> rejected("刷新令牌无效"));
        if (session.getClientChannel() != channel) throw rejected("刷新凭据不属于当前客户端");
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
                session.getFamilyId(), channel);
        session.setRotatedAt(now);
        session.setReplacedById(next.sessionId());
        sessions.save(session);
        return new RotatedSession(session.getUserId(), currentTokenVersion, next);
    }

    /** logout：撤销整个 family（不是单条 jti），多端同族会话一并失效。 */
    @Transactional
    @Override
    public void revokeByRefreshToken(String presentedToken) {
        revokeByRefreshToken(presentedToken, SessionChannel.WEB);
    }

    @Override
    @Transactional
    public void revokeByRefreshToken(String presentedToken, SessionChannel channel) {
        String[] parts = splitOrNull(presentedToken);
        if (parts == null) return;
        Long userId = sessions.findOwnerIdBySelector(parts[0]).orElse(null);
        if (userId == null || users.lockById(userId).isEmpty()) return;
        sessions.findBySelectorForUpdate(parts[0]).filter(session -> session.getClientChannel() == channel && matchesVerifier(parts[1], session))
                .ifPresent(session -> sessions.revokeFamily(session.getUserId(), session.getFamilyId(), Instant.now()));
    }

    /** Logout with a verified access principal also works when the refresh cookie is missing. */
    @Transactional
    @Override
    public void revokeByAccessSession(long userId, long sessionId) {
        if (users.lockById(userId).isEmpty()) return;
        sessions.findById(sessionId).filter(session -> session.getUserId() == userId)
                .ifPresent(session -> sessions.revokeFamily(userId, session.getFamilyId(), Instant.now()));
    }

    /** 管理端强制下线/改密场景：撤销该用户全部打开的会话 family。 */
    @Transactional
    @Override
    public void revokeAllForUser(long userId) {
        if (users.lockById(userId).isEmpty()) return;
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

    private IssuedSession openSessionInternal(long userId, long tokenVersion, Instant now, Long familyId, SessionChannel channel) {
        String selector = randomToken(SELECTOR_BYTES);
        String verifier = randomToken(VERIFIER_BYTES);
        RefreshSession session = new RefreshSession();
        session.setUserId(userId);
        // family_id 在插入前已知（登录取号或轮换继承），一次 insert 即满足 NOT NULL。
        session.setFamilyId(familyId);
        session.setClientChannel(channel);
        session.setRefreshSelector(selector);
        session.setRefreshVerifierHash(sha256Hex(verifier));
        session.setTokenVersion(tokenVersion);
        session.setIssuedAt(now);
        session.setExpiresAt(now.plus(refreshLifetime));
        session = sessions.save(session);
        return new IssuedSession(session.getId(), selector, verifier, session.getExpiresAt());
    }

    private static BusinessException rejected(String message) {
        return new BusinessException(FailureReason.REFRESH_REJECTED, message);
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

    private static boolean matchesVerifier(String verifier, RefreshSession session) {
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

}
