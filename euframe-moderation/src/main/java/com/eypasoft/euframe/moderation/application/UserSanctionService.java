package com.eypasoft.euframe.moderation.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.moderation.application.port.in.ManageUserSanctionsUseCase;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import com.eypasoft.euframe.moderation.application.port.out.UserSanctionPersistencePort;
import com.eypasoft.euframe.moderation.application.port.out.UserSanctionPersistencePort.SanctionRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 禁言处置。同时充当业务域的只读查询实现（{@link UserSanctionQuery}），
 * 这样 forum / interaction 只认契约，不认 moderation 的内部结构。
 */
@Service
public class UserSanctionService implements ManageUserSanctionsUseCase, UserSanctionQuery {

    /** 单次禁言的上限；再长就该走封禁账号，而不是无限期堵嘴。 */
    private static final int MAX_DAYS = 3650;
    private static final int MAX_HISTORY = 50;

    private final UserSanctionPersistencePort sanctions;

    public UserSanctionService(UserSanctionPersistencePort sanctions) {
        this.sanctions = sanctions;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ActiveMute> findActiveMute(long userId) {
        if (userId <= 0) return Optional.empty();
        return sanctions.findActive(userId)
                .map(row -> new ActiveMute(row.expiresAt(), row.reason()));
    }

    @Override
    @Transactional
    public SanctionRecord mute(long userId, long operatorId, Integer days, String reason) {
        if (userId <= 0) throw new BusinessException("目标用户无效");
        if (userId == operatorId) throw new BusinessException("不能禁言自己");
        if (days != null && days > MAX_DAYS) throw new BusinessException("禁言时长过长，请改用封禁账号");

        // 续期语义：先撤掉在生效的，再下一条新的。否则同一个人会挂着多条生效记录，
        // 撤销时到底撤哪条说不清，历史也读不出「当前有效期是多久」。
        sanctions.revokeActive(userId, operatorId);
        Instant expiresAt = days == null || days <= 0
                ? null
                : Instant.now().plus(Duration.ofDays(days));
        return view(sanctions.insertMute(userId, operatorId, expiresAt, normalizeReason(reason)));
    }

    @Override
    @Transactional
    public void unmute(long userId, long operatorId) {
        if (sanctions.revokeActive(userId, operatorId) == 0) {
            throw new BusinessException("该用户当前没有生效的禁言");
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<SanctionRecord> history(long userId, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, MAX_HISTORY));
        return sanctions.history(userId, safeLimit).stream().map(UserSanctionService::view).toList();
    }

    private static String normalizeReason(String reason) {
        if (reason == null) return "";
        String trimmed = reason.trim();
        return trimmed.length() > 500 ? trimmed.substring(0, 500) : trimmed;
    }

    private static SanctionRecord view(SanctionRow row) {
        return new SanctionRecord(
                Long.toString(row.id()),
                Long.toString(row.userId()),
                row.type(),
                row.reason(),
                Long.toString(row.issuedBy()),
                row.startsAt(),
                row.expiresAt(),
                row.revokedAt(),
                row.active()
        );
    }
}
