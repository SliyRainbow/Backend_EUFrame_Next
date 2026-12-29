package com.eypasoft.euframe.moderation.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.moderation.application.port.in.ManageUserSanctionsUseCase;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort.SanctionMutedNotice;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort.SanctionUnmutedNotice;
import com.eypasoft.euframe.moderation.application.port.out.UserSanctionPersistencePort;
import com.eypasoft.euframe.moderation.application.port.out.UserSanctionPersistencePort.SanctionRow;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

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
    private final IdentityAccountDirectory accounts;
    private final ModerationNotificationPort notifications;

    public UserSanctionService(UserSanctionPersistencePort sanctions,
                               IdentityAccountDirectory accounts,
                               ModerationNotificationPort notifications) {
        this.sanctions = sanctions;
        this.accounts = accounts;
        this.notifications = notifications == null ? ModerationNotificationPort.NOOP : notifications;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ActiveMute> findActiveMute(long userId) {
        if (userId <= 0) return Optional.empty();
        return sanctions.findActive(userId)
                .map(row -> new ActiveMute(row.expiresAt(), row.reason()));
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Set<Long> findMutedUserIds(java.util.Collection<Long> userIds) {
        return userIds.isEmpty() ? java.util.Set.of() : sanctions.findActiveUserIds(userIds);
    }

    @Override
    @Transactional
    public SanctionRecord mute(long userId, long operatorId, Integer days, String reason) {
        if (userId <= 0) throw new BusinessException("目标用户无效");
        if (userId == operatorId) throw new BusinessException("不能禁言自己");
        if (days != null && days > MAX_DAYS) throw new BusinessException("禁言时长过长，请改用封禁账号");
        sanctions.lockUser(userId);
        requireManagementPermission(userId, operatorId);

        // 续期语义：先撤掉在生效的，再下一条新的。否则同一个人会挂着多条生效记录，
        // 撤销时到底撤哪条说不清，历史也读不出「当前有效期是多久」。
        sanctions.revokeActive(userId, operatorId);
        Instant expiresAt = days == null || days <= 0
                ? null
                : Instant.now().plus(Duration.ofDays(days));
        String normalizedReason = normalizeReason(reason);
        SanctionRow inserted = sanctions.insertMute(userId, operatorId, expiresAt, normalizedReason);
        notifications.publishSanctionMuted(new SanctionMutedNotice(
                inserted.userId(),
                inserted.id(),
                inserted.type(),
                inserted.reason(),
                inserted.expiresAt()));
        return views(List.of(inserted)).get(0);
    }

    @Override
    @Transactional
    public void unmute(long userId, long operatorId) {
        sanctions.lockUser(userId);
        requireManagementPermission(userId, operatorId);
        Optional<SanctionRow> active = sanctions.findActive(userId);
        if (sanctions.revokeActive(userId, operatorId) == 0) {
            throw new BusinessException("该用户当前没有生效的禁言");
        }
        notifications.publishSanctionUnmuted(new SanctionUnmutedNotice(
                userId,
                active.map(SanctionRow::id).orElse(0L),
                active.map(SanctionRow::type).orElse("MUTE"),
                active.map(SanctionRow::reason).orElse("")));
    }

    private void requireManagementPermission(long targetId, long operatorId) {
        var subjects = sanctions.lockSubjects(targetId, operatorId);
        var actor = subjects.get(operatorId);
        var target = subjects.get(targetId);
        if (actor == null || !actor.active() || !List.of("ADMIN", "EDITOR").contains(actor.role())) {
            throw new BusinessException(403, "无权处置用户禁言");
        }
        if (target == null) throw new BusinessException(404, "用户不存在");
        if ("ADMIN".equals(target.role()) || ("EDITOR".equals(target.role()) && !"ADMIN".equals(actor.role()))) {
            throw new BusinessException(403, "不能处置受保护的管理账号");
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<SanctionRecord> history(long userId, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, MAX_HISTORY));
        return views(sanctions.history(userId, safeLimit));
    }

    private static String normalizeReason(String reason) {
        if (reason == null) return "";
        String trimmed = reason.trim();
        return trimmed.length() > 500 ? trimmed.substring(0, 500) : trimmed;
    }

    /** 处置人的称呼一次批量取回：历史再长也只查一次身份目录。 */
    private List<SanctionRecord> views(List<SanctionRow> rows) {
        if (rows.isEmpty()) return List.of();
        Map<Long, IdentityAccountView> operators = accounts.findByIds(
                rows.stream().map(SanctionRow::issuedBy).collect(Collectors.toSet()));
        return rows.stream().map(row -> view(row, operators.get(row.issuedBy()))).toList();
    }

    private static SanctionRecord view(SanctionRow row, IdentityAccountView operator) {
        return new SanctionRecord(
                Long.toString(row.id()),
                Long.toString(row.userId()),
                row.type(),
                row.reason(),
                Long.toString(row.issuedBy()),
                operator == null ? "用户" + row.issuedBy() : operator.displayName(),
                row.startsAt(),
                row.expiresAt(),
                row.revokedAt(),
                row.active()
        );
    }
}
