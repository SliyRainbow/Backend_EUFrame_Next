package com.eypasoft.euframe.user.developer.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.security.OpaqueCredentials;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import com.eypasoft.euframe.user.developer.application.port.in.ManagePersonalAccessTokens;
import com.eypasoft.euframe.user.developer.application.port.out.PersonalAccessTokenStore;
import com.eypasoft.euframe.user.developer.application.port.out.PersonalAccessTokenStore.ActiveOwner;
import com.eypasoft.euframe.user.identity.application.port.in.RefreshSessionUseCase;
import com.eypasoft.euframe.user.identity.application.port.in.RefreshSessionUseCase.IssuedSession;
import com.eypasoft.euframe.user.identity.domain.SessionChannel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * 个人访问令牌（PAT）应用服务。
 *
 * <p>每枚 PAT 在底层关联一条固定过期时间的 {@link SessionChannel#NATIVE} 会话，
 * 使脚本与机器人调用媒体下载票据、实时消息票据及密码修改后的全局即时作废均与 OAuth 令牌遵循同一安全闭环。</p>
 */
@Service
public class PersonalAccessTokenService implements ManagePersonalAccessTokens {

    private static final int MAX_ACTIVE_TOKENS = 20;
    private static final int MIN_EXPIRY_DAYS = 1;
    private static final int MAX_EXPIRY_DAYS = 365;

    private final PersonalAccessTokenStore store;
    private final RefreshSessionUseCase refreshSessions;
    private final ScheduledTaskRunner taskRunner;

    public PersonalAccessTokenService(PersonalAccessTokenStore store, RefreshSessionUseCase refreshSessions) {
        this(store, refreshSessions, java.util.Optional.empty());
    }

    @Autowired
    public PersonalAccessTokenService(
            PersonalAccessTokenStore store,
            RefreshSessionUseCase refreshSessions,
            java.util.Optional<ScheduledTaskRunner> taskRunner
    ) {
        this.store = store;
        this.refreshSessions = refreshSessions;
        this.taskRunner = taskRunner.orElse(null);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PersonalToken> list(long userId) {
        return store.listActive(userId);
    }

    @Override
    @Transactional
    public IssuedPersonalToken issue(long userId, IssueCommand command) {
        if (command == null) throw new BusinessException(400, "令牌参数无效");
        String normalizedName = normalizeName(command.name());
        int days = command.expiresInDays();
        if (days < MIN_EXPIRY_DAYS || days > MAX_EXPIRY_DAYS) {
            throw new BusinessException(400, "developer.invalid_token_expiry", "个人访问令牌有效期须在 1 至 365 天之间");
        }

        ActiveOwner owner = store.lockActiveOwnerAndCountTokens(userId)
                .orElseThrow(() -> new BusinessException(403, "账号状态异常，无法签发令牌"));
        if (owner.activeTokenCount() >= MAX_ACTIVE_TOKENS) {
            throw new BusinessException(409, "developer.personal_token_limit", "已达到每个账号的个人访问令牌数量上限");
        }

        Instant expiresAt = Instant.now().plus(Duration.ofDays(days));
        IssuedSession backingSession = refreshSessions.openFixedLifetimeSession(
                owner.userId(),
                owner.tokenVersion(),
                SessionChannel.NATIVE,
                expiresAt);

        String rawToken = OpaqueCredentials.issue(AccessSessionVerifier.PERSONAL_TOKEN_PREFIX);
        String prefix = rawToken.substring(0, AccessSessionVerifier.PERSONAL_TOKEN_PREFIX.length() + 8);
        PersonalToken saved = store.insert(
                owner.userId(),
                backingSession.sessionId(),
                normalizedName,
                prefix,
                OpaqueCredentials.digest(rawToken),
                expiresAt);

        return new IssuedPersonalToken(
                saved.id(),
                saved.name(),
                rawToken,
                saved.tokenPrefix(),
                saved.createdAt(),
                saved.expiresAt());
    }

    @Override
    @Transactional
    public void revoke(long userId, long tokenId) {
        if (tokenId <= 0) throw missing();
        long sessionId = store.deleteAndReturnSessionId(userId, tokenId).orElseThrow(PersonalAccessTokenService::missing);
        refreshSessions.revokeByAccessSession(userId, sessionId);
    }

    @Scheduled(fixedDelayString = "${app.oauth.pat-cleanup-delay:PT5M}")
    public void purgeExpiredTokens() {
        if (taskRunner == null) {
            store.purgeExpired(2000);
            return;
        }
        taskRunner.tryRun("oauth:purge-expired-personal-tokens", Duration.ofMinutes(2), () -> store.purgeExpired(2000));
    }

    private static String normalizeName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            throw new BusinessException(400, "developer.invalid_token_name", "令牌名称不能为空");
        }
        String trimmed = rawName.strip();
        if (trimmed.length() > 80) {
            throw new BusinessException(400, "developer.invalid_token_name", "令牌名称不能超过 80 个字符");
        }
        return trimmed;
    }

    private static BusinessException missing() {
        return new BusinessException(404, "developer.personal_token_not_found", "个人访问令牌不存在");
    }
}
