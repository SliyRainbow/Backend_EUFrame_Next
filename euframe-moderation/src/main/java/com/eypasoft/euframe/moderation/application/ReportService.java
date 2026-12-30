package com.eypasoft.euframe.moderation.application;

import com.eypasoft.euframe.common.model.PageSizePolicy;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.moderation.application.port.in.ManageReportsUseCase;
import com.eypasoft.euframe.moderation.application.port.in.MyReportsQuery;
import com.eypasoft.euframe.moderation.application.port.in.SubmitReportUseCase;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort.ReportHandledNotice;
import com.eypasoft.euframe.moderation.application.port.out.ReportPersistencePort;
import com.eypasoft.euframe.moderation.application.port.out.ReportPersistencePort.ReportRecord;
import com.eypasoft.euframe.moderation.spi.ReportTargetResolver.ReportTarget;
import com.eypasoft.euframe.moderation.application.query.ReportView;
import com.eypasoft.euframe.moderation.domain.ReportTargetType;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Locale;

/**
 * 跨域举报中心。
 *
 * 目标由各域通过 {@link ReportTargetRegistry} 解析，本服务不认识任何具体业务实体；
 * 处置只改举报单自身的状态，不代替业务域删内容——删帖/封号仍走各自的管理端，
 * 这样责任边界清楚，也避免举报中心成为一个什么都能干的后门。
 */
@Service
public class ReportService implements SubmitReportUseCase, ManageReportsUseCase, MyReportsQuery {

    private static final int MAX_DETAIL = 500;
    private static final Set<String> STATUSES = Set.of("OPEN", "RESOLVED", "DISMISSED");

    private final ReportPersistencePort reports;
    private final ReportTargetRegistry targets;
    private final IdentityAccountDirectory accounts;
    private final UserSanctionQuery sanctions;
    private final ModerationNotificationPort notifications;

    public ReportService(ReportPersistencePort reports,
                         ReportTargetRegistry targets,
                         IdentityAccountDirectory accounts,
                         UserSanctionQuery sanctions,
                         ModerationNotificationPort notifications) {
        this.reports = reports;
        this.targets = targets;
        this.accounts = accounts;
        this.sanctions = sanctions;
        this.notifications = notifications == null ? ModerationNotificationPort.NOOP : notifications;
    }

    // ---------- 用户侧 ----------

    @Override
    @Transactional
    public void submit(long reporterId, ReportTargetType targetType, long targetId, String reason, String detail) {
        if (targetType == null || !targets.supports(targetType)) {
            throw new BusinessException(400, "不支持举报该类型的内容");
        }
        ReportTarget target = targets.resolveOne(targetType, targetId)
                .orElseThrow(() -> new BusinessException(404, "举报的内容不存在"));
        if (target.authorId() == reporterId) {
            throw new BusinessException(400, "不能举报自己");
        }
        reports.insert(targetType.name(), targetId, reporterId, normalizeReason(reason), normalizeDetail(detail));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ReportView.MyItem> listMine(long reporterId, String status, int page, int size) {
        String normalizedStatus = normalizeFilter(status, STATUSES, "举报状态无效");
        int pageSize = PageSizePolicy.PUBLIC.resolve(size);
        int pageIndex = Math.max(0, page - 1);

        long total = reports.countByReporter(reporterId, normalizedStatus);
        List<ReportRecord> rows = reports.pageByReporter(reporterId, normalizedStatus, (long) pageIndex * pageSize, pageSize);
        Map<ReportTargetType, Map<Long, ReportTarget>> resolved = targets.resolveAll(groupTargetIds(rows));

        List<ReportView.MyItem> items = rows.stream()
                .map(row -> toMyItem(row, resolved))
                .toList();
        return pageResult(items, total, pageIndex, pageSize);
    }

    // ---------- 管理侧 ----------

    @Override
    @Transactional(readOnly = true)
    public PageResult<ReportView.Item> list(String status, String targetType, int page, int size) {
        String normalizedStatus = normalizeFilter(status, STATUSES, "举报状态无效");
        String normalizedType = normalizeTargetTypeFilter(targetType);
        int pageSize = PageSizePolicy.BACKOFFICE.resolve(size);
        int pageIndex = Math.max(0, page - 1);

        long total = reports.count(normalizedStatus, normalizedType);
        List<ReportRecord> rows = reports.page(normalizedStatus, normalizedType, (long) pageIndex * pageSize, pageSize);

        Map<ReportTargetType, Map<Long, ReportTarget>> resolved = targets.resolveAll(groupTargetIds(rows));
        // 被举报内容的作者也要进人名表（列表要显示"谁发的"并支持一键禁言）
        Set<Long> peopleIds = new LinkedHashSet<>(collectPeopleIds(rows));
        Set<Long> authorIds = collectTargetAuthorIds(rows, resolved);
        peopleIds.addAll(authorIds);
        Map<Long, IdentityAccountView> people = accounts.findByIds(peopleIds);
        Set<Long> mutedAuthors = sanctions.findMutedUserIds(authorIds);

        List<ReportView.Item> items = rows.stream()
                .map(row -> toItem(row, resolved, people, mutedAuthors))
                .toList();
        return pageResult(items, total, pageIndex, pageSize);
    }

    private static <T> PageResult<T> pageResult(List<T> items, long total, int pageIndex, int pageSize) {
        int totalPages = (int) Math.ceil(total / (double) pageSize);
        return new PageResult<>(items, total, totalPages, pageIndex, pageSize,
                pageIndex == 0, pageIndex >= totalPages - 1, items.isEmpty(), items.size());
    }

    @Override
    @Transactional
    public void handle(long reportId, Resolution resolution, String note, long operatorId) {
        ReportRecord report = reports.findById(reportId)
                .orElseThrow(() -> new BusinessException(404, "举报不存在"));
        if (!"OPEN".equals(report.status())) {
            throw new BusinessException(400, "该举报已被处置");
        }
        String normalizedNote = normalizeDetail(note);
        if (!reports.markHandled(reportId, resolution.name(), normalizedNote, operatorId)) {
            throw new BusinessException(400, "处置失败，请刷新后重试");
        }
        notifications.publishReportHandled(new ReportHandledNotice(
                report.reporterId(),
                report.id(),
                report.targetType(),
                report.targetId(),
                report.reason(),
                resolution.name(),
                normalizedNote));
    }

    @Override
    @Transactional(readOnly = true)
    public ReportView.Summary summary() {
        Map<String, Long> byType = reports.countOpenByTargetType();
        return new ReportView.Summary(byType.values().stream().mapToLong(Long::longValue).sum(), byType);
    }

    @Override
    @Transactional(readOnly = true)
    public long countOpen() {
        return reports.count("OPEN", null);
    }

    // ---------- 组装 ----------

    private static Map<ReportTargetType, Collection<Long>> groupTargetIds(List<ReportRecord> rows) {
        Map<ReportTargetType, Collection<Long>> grouped = new EnumMap<>(ReportTargetType.class);
        for (ReportRecord row : rows) {
            ReportTargetType.parse(row.targetType())
                    .ifPresent(type -> grouped.computeIfAbsent(type, key -> new ArrayList<>()).add(row.targetId()));
        }
        return grouped;
    }

    /** 被举报内容的作者集合；目标已删除（解析不到）的行没有作者。 */
    private static Set<Long> collectTargetAuthorIds(
            List<ReportRecord> rows,
            Map<ReportTargetType, Map<Long, ReportTarget>> resolved
    ) {
        Set<Long> ids = new LinkedHashSet<>();
        for (ReportRecord row : rows) {
            ReportTargetType.parse(row.targetType())
                    .map(type -> resolved.getOrDefault(type, Map.of()).get(row.targetId()))
                    .filter(target -> target.authorId() > 0)
                    .ifPresent(target -> ids.add(target.authorId()));
        }
        return ids;
    }

    private static Set<Long> collectPeopleIds(List<ReportRecord> rows) {
        Set<Long> ids = new HashSet<>();
        for (ReportRecord row : rows) {
            ids.add(row.reporterId());
            if (row.handledBy() != null) ids.add(row.handledBy());
        }
        return ids;
    }

    private static ReportView.Item toItem(ReportRecord row,
                                          Map<ReportTargetType, Map<Long, ReportTarget>> resolved,
                                          Map<Long, IdentityAccountView> people,
                                          Set<Long> mutedAuthors) {
        ReportTarget target = ReportTargetType.parse(row.targetType())
                .map(type -> resolved.getOrDefault(type, Map.of()).get(row.targetId()))
                .orElse(null);
        Long authorId = target == null || target.authorId() <= 0 ? null : target.authorId();
        return new ReportView.Item(
                row.id(),
                row.targetType(),
                row.targetId(),
                target == null ? "" : target.excerpt(),
                target == null ? "" : target.link(),
                target == null,
                authorId,
                authorId == null ? null : displayName(people.get(authorId), authorId),
                authorId != null && mutedAuthors.contains(authorId),
                row.reporterId(),
                displayName(people.get(row.reporterId()), row.reporterId()),
                row.reason(),
                row.detail(),
                row.status(),
                row.handledBy(),
                row.handledBy() == null ? null : displayName(people.get(row.handledBy()), row.handledBy()),
                row.handledNote(),
                row.handledAt(),
                row.createdAt());
    }

    private static ReportView.MyItem toMyItem(ReportRecord row,
                                              Map<ReportTargetType, Map<Long, ReportTarget>> resolved) {
        ReportTarget target = ReportTargetType.parse(row.targetType())
                .map(type -> resolved.getOrDefault(type, Map.of()).get(row.targetId()))
                .orElse(null);
        return new ReportView.MyItem(
                row.id(),
                row.targetType(),
                row.targetId(),
                target == null ? "" : target.excerpt(),
                target == null ? "" : target.link(),
                target == null,
                row.reason(),
                row.detail(),
                row.status(),
                row.handledNote(),
                row.createdAt(),
                row.handledAt());
    }

    private static String displayName(IdentityAccountView account, long fallbackId) {
        if (account == null) return "用户" + fallbackId;
        if (account.nickname() != null && !account.nickname().isBlank()) return account.nickname().trim();
        if (account.username() != null && !account.username().isBlank()) return account.username().trim();
        return "用户" + fallbackId;
    }

    // ---------- 输入规整 ----------

    private static String normalizeReason(String reason) {
        String normalized = reason == null ? "" : reason.trim().toUpperCase(Locale.ROOT);
        if (!SubmitReportUseCase.REASONS.contains(normalized)) {
            throw new BusinessException(400, "举报原因无效");
        }
        return normalized;
    }

    private static String normalizeDetail(String detail) {
        if (detail == null) return "";
        String normalized = detail.trim();
        if (normalized.length() > MAX_DETAIL) {
            throw new BusinessException(400, "补充说明最长 " + MAX_DETAIL + " 字");
        }
        return normalized;
    }

    private static String normalizeFilter(String raw, Set<String> allowed, String message) {
        if (raw == null || raw.isBlank()) return null;
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!allowed.contains(normalized)) throw new BusinessException(400, message);
        return normalized;
    }

    private static String normalizeTargetTypeFilter(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return ReportTargetType.parse(raw)
                .orElseThrow(() -> new BusinessException(400, "举报目标类型无效"))
                .name();
    }
}
