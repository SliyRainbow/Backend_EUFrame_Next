package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.api.ManageForumModeratorsUseCase;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumModerationAuditPort;
import com.eypasoft.euframe.forum.application.port.out.ForumModeratorApplicationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumModeratorApplicationPort.ApplicationRow;
import com.eypasoft.euframe.forum.application.port.out.ForumModeratorPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumModeratorPersistencePort.ModeratorRow;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.Locale;

/** 版主任免（管理员专用）。任免同样写审计流水，便于回溯"谁给谁发的权"。 */
@Service
public class ForumModeratorAdminService implements ManageForumModeratorsUseCase {

    private final ForumModeratorPersistencePort moderators;
    private final ForumBoardPersistencePort boards;
    private final ForumAuthorDirectoryPort people;
    private final ForumModerationAuditPort audit;
    private final ForumModeratorApplicationPort applications;
    private final ForumNotificationPort notifications;

    public ForumModeratorAdminService(ForumModeratorPersistencePort moderators,
                                      ForumBoardPersistencePort boards,
                                      ForumAuthorDirectoryPort people,
                                      ForumModerationAuditPort audit,
                                      ForumModeratorApplicationPort applications) {
        this(moderators, boards, people, audit, applications, notification -> { });
    }

    @Autowired
    public ForumModeratorAdminService(ForumModeratorPersistencePort moderators,
                                      ForumBoardPersistencePort boards,
                                      ForumAuthorDirectoryPort people,
                                      ForumModerationAuditPort audit,
                                      ForumModeratorApplicationPort applications,
                                      ForumNotificationPort notifications) {
        this.moderators = moderators;
        this.boards = boards;
        this.people = people;
        this.audit = audit;
        this.applications = applications;
        this.notifications = notifications == null ? notification -> { } : notifications;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ModeratorEntry> list(long boardId) {
        List<ModeratorRow> rows = moderators.listByBoard(requireBoard(boardId));
        if (rows.isEmpty()) return List.of();
        Map<Long, AuthorSummary> directory = people.findByIds(rows.stream()
                .map(ModeratorRow::userId)
                .collect(Collectors.toCollection(LinkedHashSet::new)));
        return rows.stream().map(row -> {
            AuthorSummary person = directory.get(row.userId());
            return new ModeratorEntry(
                    Long.toString(row.userId()),
                    person == null ? "用户" + row.userId() : person.displayName(),
                    person == null || person.avatarUrl() == null ? "" : person.avatarUrl(),
                    row.grantedAt());
        }).toList();
    }

    @Override
    @Transactional
    public boolean grant(long boardId, long userId, long operatorId) {
        long board = requireBoard(boardId);
        if (userId <= 0) throw new BusinessException(400, "用户无效");
        // 目标必须是真实存在的账号，否则会留下一条指向空气的授权
        if (people.findByIds(Set.of(userId)).get(userId) == null) {
            throw new BusinessException(404, "用户不存在");
        }
        boolean added = moderators.grant(board, userId, operatorId);
        if (added) audit.append("BOARD", board, operatorId, "GRANT_MODERATOR", "user=" + userId);
        return added;
    }

    @Override
    @Transactional
    public boolean revoke(long boardId, long userId, long operatorId) {
        long board = requireBoard(boardId);
        boolean removed = moderators.revoke(board, userId);
        if (removed) audit.append("BOARD", board, operatorId, "REVOKE_MODERATOR", "user=" + userId);
        return removed;
    }

    // ---------- 版主申请 ----------

    @Override
    @Transactional(readOnly = true)
    public List<ApplicationEntry> listApplications(String status) {
        List<ApplicationRow> rows = applications.list(normalizeStatus(status), 200);
        if (rows.isEmpty()) return List.of();
        Map<Long, AuthorSummary> directory = people.findByIds(rows.stream()
                .map(ApplicationRow::userId)
                .collect(Collectors.toCollection(LinkedHashSet::new)));
        return rows.stream().map(row -> {
            AuthorSummary person = directory.get(row.userId());
            return new ApplicationEntry(
                    Long.toString(row.id()),
                    Long.toString(row.boardId()),
                    row.boardName(),
                    Long.toString(row.userId()),
                    person == null ? "用户" + row.userId() : person.displayName(),
                    person == null || person.avatarUrl() == null ? "" : person.avatarUrl(),
                    row.reason(),
                    row.status(),
                    row.createdAt());
        }).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public long countApplications(String status) {
        return applications.count(normalizeStatus(status));
    }

    @Override
    @Transactional
    public void approveApplication(long applicationId, long operatorId, String note) {
        ApplicationRow row = requirePending(applicationId);
        // 先授权再标记：授权失败时申请仍留在收件箱里，不会出现"批了却没权限"
        boolean granted = moderators.grant(row.boardId(), row.userId(), operatorId);
        if (granted) {
            audit.append("BOARD", row.boardId(), operatorId, "GRANT_MODERATOR",
                    "user=" + row.userId() + " (申请 #" + applicationId + ")");
        }
        String trimmedNote = trimNote(note);
        applications.handle(applicationId, "APPROVED", operatorId, trimmedNote);
        notifyApplicationResult(row, ForumNotificationPort.TYPE_MODERATOR_APPROVED, trimmedNote, applicationId);
    }

    @Override
    @Transactional
    public void rejectApplication(long applicationId, long operatorId, String note) {
        ApplicationRow row = requirePending(applicationId);
        String trimmedNote = trimNote(note);
        applications.handle(applicationId, "REJECTED", operatorId, trimmedNote);
        notifyApplicationResult(row, ForumNotificationPort.TYPE_MODERATOR_REJECTED, trimmedNote, applicationId);
    }

    private void notifyApplicationResult(ApplicationRow row, String type, String note, long applicationId) {
        Map<String, String> payload = new HashMap<>();
        payload.put("title", row.boardName() == null ? "" : row.boardName());
        if (note != null && !note.isBlank()) {
            payload.put("reason", note);
        }
        notifications.publish(new ForumNotificationPort.ForumNotification(
                row.userId(), type, null, "BOARD", row.boardId(), payload, type + ":" + applicationId
        ));
    }

    private ApplicationRow requirePending(long applicationId) {
        ApplicationRow row = applications.findById(applicationId)
                .orElseThrow(() -> new BusinessException(404, "申请不存在"));
        if (!"PENDING".equals(row.status())) throw new BusinessException(400, "该申请已处理过");
        return row;
    }

    private static String normalizeStatus(String status) {
        if (status == null || status.isBlank()) return null;
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("PENDING", "APPROVED", "REJECTED").contains(normalized)) {
            throw new BusinessException(400, "无效的申请状态");
        }
        return normalized;
    }

    private static String trimNote(String note) {
        if (note == null) return null;
        String trimmed = note.trim();
        if (trimmed.length() > 500) throw new BusinessException(400, "处理备注最长 500 字");
        return trimmed.isEmpty() ? null : trimmed;
    }

    private long requireBoard(long boardId) {
        return boards.findAnyById(boardId)
                .orElseThrow(() -> new BusinessException(404, "版块不存在"))
                .id();
    }
}
