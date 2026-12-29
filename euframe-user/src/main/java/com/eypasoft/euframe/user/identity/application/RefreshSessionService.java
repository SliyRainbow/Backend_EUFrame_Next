package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.exception.FailureReason;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.user.identity.application.port.in.RefreshSessionUseCase;
import com.eypasoft.euframe.user.identity.application.port.out.IdentityAccountPersistencePort;
import com.eypasoft.euframe.user.identity.application.port.out.RefreshSessionPersistencePort;
import com.eypasoft.euframe.user.identity.domain.RefreshSession;
import com.eypasoft.euframe.user.identity.domain.SessionChannel;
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
import java.util.List;
import java.util.Objects;
import java.util.UUID;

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
        return openSession(userId, tokenVersion, SessionChannel.WEB);
    }

    @Override
    @Transactional
    public IssuedSession openSession(long userId, long tokenVersion, SessionChannel channel) {
        Instant now = Instant.now();
        return openSessionInternal(userId, tokenVersion, now, now.plus(refreshLifetime), sessions.nextFamilyId(), channel, null);
    }

    @Override
    @Transactional
    public IssuedSession openApplicationSession(long userId, long tokenVersion, UUID applicationId) {
        Objects.requireNonNull(applicationId, "applicationId");
        Instant now = Instant.now();
        return openSessionInternal(userId, tokenVersion, now, now.plus(refreshLifetime), sessions.nextFamilyId(),
                SessionChannel.NATIVE, applicationId);
    }

    @Override
    @Transactional
    public IssuedSession openFixedLifetimeSession(long userId, long tokenVersion, SessionChannel channel, Instant expiresAt) {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(expiresAt, "expiresAt");
        Instant now = Instant.now();
        if (!expiresAt.isAfter(now)) throw new BusinessException(400, "令牌有效期必须晚于当前时间");
        return openSessionInternal(userId, tokenVersion, now, expiresAt, sessions.nextFamilyId(), channel, null);
    }

    /**
     * 用旧刷新令牌换取新 access + 新刷新令牌（一次性轮换）。
     *
     * <p>noRollbackFor：盗用分支先撤销 family 再抛拒绝——拒绝是业务结果而非数据
     * 一致性错误，已写入的撤销必须随本事务提交（若让异常回滚，撤销会被一起
     * 卷掉，盗用者反而保住会话）。其余拒绝分支没有写入，提交无副作用。</p>
     */
    @Transactional(noRollbackFor = BusinessException.class)
    @Override
    public RotatedSession rotate(String presentedToken) {
        return rotate(presentedToken, SessionChannel.WEB);
    }

    @Override
    @Transactional(noRollbackFor = BusinessException.class)
    public RotatedSession rotate(String presentedToken, SessionChannel channel) {
        return rotateInternal(presentedToken, channel, null, false);
    }

    @Override
    @Transactional(noRollbackFor = BusinessException.class)
    public RotatedSession rotateApplicationSession(String presentedToken, UUID applicationId) {
        Objects.requireNonNull(applicationId, "applicationId");
        return rotateInternal(presentedToken, SessionChannel.NATIVE, applicationId, true);
    }

    private RotatedSession rotateInternal(
            String presentedToken,
            SessionChannel channel,
            UUID expectedApplicationId,
            boolean requireApplicationMatch
    ) {
        Instant now = Instant.now();
        String[] parts = split(presentedToken);
        long userId = sessions.findOwnerIdBySelector(parts[0]).orElseThrow(() -> rejected("刷新令牌无效"));
        var user = users.lockById(userId).orElseThrow(() -> rejected("登录状态已失效，请重新登录"));
        if (!Integer.valueOf(1).equals(user.getStatus())) throw rejected("登录状态已失效，请重新登录");
        long currentTokenVersion = user.getTokenVersion() == null ? 0 : user.getTokenVersion();
        RefreshSession session = sessions.findBySelectorForUpdate(parts[0])
                .orElseThrow(() -> rejected("刷新令牌无效"));
        if (session.getClientChannel() != channel) throw rejected("刷新凭据不属于当前客户端");
        if (requireApplicationMatch && !Objects.equals(expectedApplicationId, session.getApplicationId())) {
            throw rejected("刷新凭据不属于当前应用");
        }
        if (!requireApplicationMatch && session.getApplicationId() != null) {
            throw rejected("刷新凭据不属于当前客户端");
        }
        if (session.getRotatedAt() != null) {
            sessions.revokeFamily(session.getUserId(), session.getFamilyId(), now);
            log.warn("Refresh token reuse detected; family revoked userId={} familyId={}",
                    session.getUserId(), session.getFamilyId());
            throw rejected("登录状态已失效，请重新登录");
        }
        if (session.getRevokedAt() != null || !session.getExpiresAt().isAfter(now)) {
            throw rejected("登录状态已失效，请重新登录");
        }
        if (!matchesVerifier(parts[1], session)) {
            sessions.revokeFamily(session.getUserId(), session.getFamilyId(), now);
            log.warn("Refresh verifier mismatch; family revoked userId={}", session.getUserId());
            throw rejected("登录状态已失效，请重新登录");
        }
        if (session.getTokenVersion() != currentTokenVersion) {
            throw rejected("凭证已更新，请重新登录");
        }

        IssuedSession next = openSessionInternal(session.getUserId(), currentTokenVersion, now,
                now.plus(refreshLifetime), session.getFamilyId(), channel, session.getApplicationId());
        session.setRotatedAt(now);
        session.setReplacedById(next.sessionId());
        sessions.save(session);
        return new RotatedSession(session.getUserId(), currentTokenVersion, next);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ActiveSession> listActiveSessions(long userId, Long currentSessionId) {
        Instant now = Instant.now();
        Long currentFamilyId = currentSessionId == null ? null
                : sessions.findById(currentSessionId)
                .filter(session -> Long.valueOf(userId).equals(session.getUserId()))
                .map(RefreshSession::getFamilyId)
                .orElse(null);
        return sessions.findActiveInteractiveSessions(userId, now).stream()
                .map(session -> new ActiveSession(
                        session.getId(),
                        session.getFamilyId(),
                        session.getClientChannel(),
                        session.getIssuedAt(),
                        session.getExpiresAt(),
                        currentFamilyId != null && currentFamilyId.equals(session.getFamilyId())
                ))
                .toList();
    }

    @Override
    @Transactional
    public void revokeUserSession(long userId, long sessionId) {
        if (sessionId <= 0) {
            throw new BusinessException(404, "auth.session_not_found", "会话不存在或已失效");
        }
        if (users.lockById(userId).isEmpty()) {
            throw new BusinessException(404, "auth.session_not_found", "会话不存在或已失效");
        }
        Instant now = Instant.now();
        RefreshSession session = sessions.findById(sessionId)
                .filter(candidate -> Long.valueOf(userId).equals(candidate.getUserId()))
                .filter(candidate -> candidate.getRevokedAt() == null && candidate.getExpiresAt().isAfter(now))
                .filter(candidate -> !sessions.isPersonalAccessTokenSession(candidate.getId()))
                .orElseThrow(() -> new BusinessException(404, "auth.session_not_found", "会话不存在或已失效"));
        sessions.revokeFamily(userId, session.getFamilyId(), now);
    }

    @Override
    @Transactional
    public void revokeOtherSessions(long userId, long currentSessionId) {
        if (currentSessionId <= 0 || users.lockById(userId).isEmpty()) {
            throw new BusinessException(401, "未登录");
        }
        RefreshSession current = sessions.findById(currentSessionId)
                .filter(candidate -> Long.valueOf(userId).equals(candidate.getUserId()))
                .orElseThrow(() -> new BusinessException(401, "未登录"));
        sessions.revokeOtherInteractiveSessions(userId, current.getFamilyId(), Instant.now());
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
        sessions.findBySelectorForUpdate(parts[0])
                .filter(session -> session.getClientChannel() == channel
                        && session.getApplicationId() == null
                        && matchesVerifier(parts[1], session))
                .ifPresent(session -> sessions.revokeFamily(session.getUserId(), session.getFamilyId(), Instant.now()));
    }

    @Override
    @Transactional
    public void revokeApplicationRefreshToken(String presentedToken, UUID applicationId) {
        Objects.requireNonNull(applicationId, "applicationId");
        String[] parts = splitOrNull(presentedToken);
        if (parts == null) return;
        Long userId = sessions.findOwnerIdBySelector(parts[0]).orElse(null);
        if (userId == null || users.lockById(userId).isEmpty()) return;
        sessions.findBySelectorForUpdate(parts[0])
                .filter(session -> session.getClientChannel() == SessionChannel.NATIVE
                        && applicationId.equals(session.getApplicationId())
                        && matchesVerifier(parts[1], session))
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

    @Override
    @Transactional
    public void revokeApplicationAccessSession(long userId, long sessionId, UUID applicationId) {
        Objects.requireNonNull(applicationId, "applicationId");
        if (users.lockById(userId).isEmpty()) return;
        sessions.findById(sessionId)
                .filter(session -> session.getUserId() == userId && applicationId.equals(session.getApplicationId()))
                .ifPresent(session -> sessions.revokeFamily(userId, session.getFamilyId(), Instant.now()));
    }

    @Override
    @Transactional
    public void revokeByUserAndApplication(long userId, UUID applicationId) {
        Objects.requireNonNull(applicationId, "applicationId");
        if (users.lockById(userId).isEmpty()) return;
        sessions.revokeByUserAndApplication(userId, applicationId, Instant.now());
    }

    @Override
    @Transactional
    public void revokeByApplication(UUID applicationId) {
        Objects.requireNonNull(applicationId, "applicationId");
        sessions.revokeByApplication(applicationId, Instant.now());
    }

    /** 管理端强制下线/改密场景：撤销该用户全部打开的会话 family。 */
    @Transactional
    @Override
    public void revokeAllForUser(long userId) {
        if (users.lockById(userId).isEmpty()) return;
        sessions.revokeAllForUser(userId, Instant.now());
    }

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

    private IssuedSession openSessionInternal(
            long userId,
            long tokenVersion,
            Instant now,
            Instant expiresAt,
            Long familyId,
            SessionChannel channel,
            UUID applicationId
    ) {
        String selector = randomToken(SELECTOR_BYTES);
        String verifier = randomToken(VERIFIER_BYTES);
        RefreshSession session = new RefreshSession();
        session.setUserId(userId);
        session.setFamilyId(familyId);
        session.setApplicationId(applicationId);
        session.setClientChannel(channel);
        session.setRefreshSelector(selector);
        session.setRefreshVerifierHash(sha256Hex(verifier));
        session.setTokenVersion(tokenVersion);
        session.setIssuedAt(now);
        session.setExpiresAt(expiresAt);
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
