package com.eypasoft.euframe.moderation.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.moderation.application.port.in.ManageSanctionAppealsUseCase;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort.AppealHandledNotice;
import com.eypasoft.euframe.moderation.application.port.out.SanctionAppealPersistencePort;
import com.eypasoft.euframe.moderation.application.port.out.SanctionAppealPersistencePort.AppealRow;
import com.eypasoft.euframe.moderation.application.port.out.UserSanctionPersistencePort;
import com.eypasoft.euframe.moderation.application.port.out.UserSanctionPersistencePort.SanctionRow;
import com.eypasoft.euframe.moderation.application.query.SanctionAppealView.AdminAppealItem;
import com.eypasoft.euframe.moderation.application.query.SanctionAppealView.AppealSummary;
import com.eypasoft.euframe.moderation.application.query.SanctionAppealView.MyAppealItem;
import com.eypasoft.euframe.moderation.application.query.SanctionAppealView.MySanctionItem;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 用户处罚记录查询与处罚申诉审核用例。
 */
@Service
public class SanctionAppealService implements ManageSanctionAppealsUseCase {

    private static final int MAX_HISTORY = 50;
    private static final int MAX_TEXT_LENGTH = 500;
    private static final Set<String> STATUSES = Set.of("PENDING", "APPROVED", "REJECTED");

    private final UserSanctionPersistencePort sanctions;
    private final SanctionAppealPersistencePort appeals;
    private final IdentityAccountDirectory accounts;
    private final ModerationNotificationPort notifications;

    public SanctionAppealService(UserSanctionPersistencePort sanctions,
                                 SanctionAppealPersistencePort appeals,
                                 IdentityAccountDirectory accounts,
                                 ModerationNotificationPort notifications) {
        this.sanctions = sanctions;
        this.appeals = appeals;
        this.accounts = accounts;
        this.notifications = notifications == null ? ModerationNotificationPort.NOOP : notifications;
    }

    @Override
    @Transactional(readOnly = true)
    public List<MySanctionItem> listMySanctions(long userId, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, MAX_HISTORY));
        List<SanctionRow> rows = sanctions.history(userId, safeLimit);
        if (rows.isEmpty()) return List.of();
        Set<Long> sanctionIds = rows.stream().map(SanctionRow::id).collect(Collectors.toSet());
        Map<Long, AppealRow> latestAppeals = appeals.findLatestBySanctionIds(sanctionIds);
        return rows.stream().map(row -> toMySanctionItem(row, latestAppeals.get(row.id()))).toList();
    }

    @Override
    @Transactional
    public MyAppealItem submitAppeal(long userId, long sanctionId, String reason) {
        String normalizedReason = normalizeRequiredReason(reason);
        SanctionRow sanction = sanctions.findById(sanctionId)
                .orElseThrow(() -> new BusinessException(404, "处罚记录不存在"));
        if (sanction.userId() != userId) {
            throw new BusinessException(403, "只能对本人的处罚记录提交申诉");
        }
        AppealRow inserted = appeals.insertPending(sanctionId, userId, normalizedReason)
                .orElseThrow(() -> new BusinessException(409, "该处罚已有处理中的申诉，请勿重复提交"));
        return toMyAppealItem(inserted);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<AdminAppealItem> listAppeals(String status, int page, int size) {
        String normalizedStatus = normalizeStatusFilter(status);
        int pageSize = PageSizePolicy.BACKOFFICE.resolve(size);
        int pageIndex = Math.max(0, page - 1);

        long total = appeals.count(normalizedStatus);
        List<AppealRow> rows = appeals.page(normalizedStatus, (long) pageIndex * pageSize, pageSize);
        List<AdminAppealItem> items = toAdminItems(rows);
        int totalPages = (int) Math.ceil(total / (double) pageSize);
        return new PageResult<>(items, total, totalPages, pageIndex, pageSize,
                pageIndex == 0, pageIndex >= totalPages - 1, items.isEmpty(), items.size());
    }

    @Override
    @Transactional
    public AdminAppealItem handleAppeal(long appealId, Decision decision, String reviewNote,
                                        boolean liftSanction, long operatorId) {
        if (decision == null) {
            throw new BusinessException(400, "审核结论无效");
        }
        String normalizedNote = normalizeOptionalNote(reviewNote);
        AppealRow existing = appeals.findById(appealId)
                .orElseThrow(() -> new BusinessException(404, "申诉记录不存在"));
        if (!"PENDING".equals(existing.status())) {
            throw new BusinessException(400, "该申诉已被审核处理");
        }

        sanctions.lockUser(existing.userId());
        requireManagementPermission(existing.userId(), operatorId);

        AppealRow updated = appeals.markHandled(appealId, decision.name(), normalizedNote, operatorId)
                .orElseThrow(() -> new BusinessException(400, "该申诉已被审核处理，请刷新后重试"));

        boolean sanctionLifted = false;
        if (decision == Decision.APPROVED && liftSanction) {
            sanctionLifted = sanctions.revokeByIdIfActive(existing.sanctionId(), operatorId) > 0;
        }

        notifications.publishAppealHandled(new AppealHandledNotice(
                existing.userId(),
                updated.id(),
                existing.sanctionId(),
                decision.name(),
                normalizedNote,
                sanctionLifted));

        return toAdminItems(List.of(updated)).getFirst();
    }

    private void requireManagementPermission(long targetId, long operatorId) {
        var subjects = sanctions.lockSubjects(targetId, operatorId);
        var actor = subjects.get(operatorId);
        var target = subjects.get(targetId);
        if (actor == null || !actor.active() || !List.of("ADMIN", "EDITOR").contains(actor.role())) {
            throw new BusinessException(403, "无权审核处罚申诉");
        }
        if (target == null) {
            throw new BusinessException(404, "用户不存在");
        }
        if ("ADMIN".equals(target.role()) || ("EDITOR".equals(target.role()) && !"ADMIN".equals(actor.role()))) {
            throw new BusinessException(403, "不能处置受保护的管理账号");
        }
    }

    private List<AdminAppealItem> toAdminItems(List<AppealRow> rows) {
        if (rows.isEmpty()) return List.of();
        Set<Long> sanctionIds = rows.stream().map(AppealRow::sanctionId).collect(Collectors.toSet());
        Map<Long, SanctionRow> sanctionMap = sanctions.findByIds(sanctionIds);

        Set<Long> peopleIds = new HashSet<>();
        for (AppealRow row : rows) {
            peopleIds.add(row.userId());
            if (row.reviewedBy() != null) peopleIds.add(row.reviewedBy());
        }
        Map<Long, IdentityAccountView> people = accounts.findByIds(peopleIds);

        return rows.stream().map(row -> {
            SanctionRow sanction = sanctionMap.get(row.sanctionId());
            return new AdminAppealItem(
                    row.id(),
                    row.sanctionId(),
                    row.userId(),
                    displayName(people.get(row.userId()), row.userId()),
                    sanction == null ? "MUTE" : sanction.type(),
                    sanction == null ? "" : sanction.reason(),
                    sanction == null ? null : sanction.startsAt(),
                    sanction == null ? null : sanction.expiresAt(),
                    sanction == null ? null : sanction.revokedAt(),
                    sanction != null && sanction.active(),
                    row.reason(),
                    row.status(),
                    row.reviewedBy(),
                    row.reviewedBy() == null ? null : displayName(people.get(row.reviewedBy()), row.reviewedBy()),
                    row.reviewNote(),
                    row.reviewedAt(),
                    row.createdAt());
        }).toList();
    }

    private static MySanctionItem toMySanctionItem(SanctionRow row, AppealRow latestAppeal) {
        AppealSummary summary = latestAppeal == null ? null : new AppealSummary(
                latestAppeal.id(),
                latestAppeal.status(),
                latestAppeal.reason(),
                latestAppeal.reviewNote(),
                latestAppeal.createdAt(),
                latestAppeal.reviewedAt());
        return new MySanctionItem(
                row.id(),
                row.type(),
                row.reason(),
                row.startsAt(),
                row.expiresAt(),
                row.revokedAt(),
                row.active(),
                latestAppeal == null ? null : latestAppeal.status(),
                summary);
    }

    private static MyAppealItem toMyAppealItem(AppealRow row) {
        return new MyAppealItem(
                row.id(),
                row.sanctionId(),
                row.reason(),
                row.status(),
                row.reviewNote(),
                row.reviewedAt(),
                row.createdAt());
    }

    private static String displayName(IdentityAccountView account, long fallbackId) {
        if (account == null) return "用户" + fallbackId;
        if (account.nickname() != null && !account.nickname().isBlank()) return account.nickname().trim();
        if (account.username() != null && !account.username().isBlank()) return account.username().trim();
        return "用户" + fallbackId;
    }

    private static String normalizeRequiredReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new BusinessException(400, "申诉理由不能为空");
        }
        String trimmed = reason.trim();
        if (trimmed.length() > MAX_TEXT_LENGTH) {
            throw new BusinessException(400, "申诉理由最长 " + MAX_TEXT_LENGTH + " 字");
        }
        return trimmed;
    }

    private static String normalizeOptionalNote(String note) {
        if (note == null) return "";
        String trimmed = note.trim();
        if (trimmed.length() > MAX_TEXT_LENGTH) {
            throw new BusinessException(400, "审核备注最长 " + MAX_TEXT_LENGTH + " 字");
        }
        return trimmed;
    }

    private static String normalizeStatusFilter(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!STATUSES.contains(normalized)) {
            throw new BusinessException(400, "申诉状态无效");
        }
        return normalized;
    }
}
