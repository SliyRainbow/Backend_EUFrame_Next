package com.eypasoft.euframe.moderation.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface ReportPersistencePort {

    /** 已有同 (目标, 举报人) 的未处置举报时返回 false（静默合并，不视为错误）。 */
    boolean insert(String targetType, long targetId, long reporterId, String reason, String detail);

    Optional<ReportRecord> findById(long reportId);

    /** status / targetType 为 null 表示不过滤。 */
    List<ReportRecord> page(String status, String targetType, long offset, int limit);

    long count(String status, String targetType);

    /** 分页查询指定举报人提交的举报记录；status 为 null 表示不过滤。 */
    List<ReportRecord> pageByReporter(long reporterId, String status, long offset, int limit);

    long countByReporter(long reporterId, String status);

    /** 目标类型 → 未处置数；无未处置举报的类型不出现。 */
    Map<String, Long> countOpenByTargetType();

    /** 仅 OPEN 可处置；命中返回 true。 */
    boolean markHandled(long reportId, String resolution, String note, long operatorId);

    record ReportRecord(
            long id,
            String targetType,
            long targetId,
            long reporterId,
            String reason,
            String detail,
            String status,
            Long handledBy,
            String handledNote,
            Instant handledAt,
            Instant createdAt
    ) { }
}
