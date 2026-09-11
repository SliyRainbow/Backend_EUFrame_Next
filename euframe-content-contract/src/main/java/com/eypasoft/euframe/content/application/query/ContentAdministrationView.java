package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;

import java.time.Instant;
import java.util.List;

public final class ContentAdministrationView {
    private ContentAdministrationView() { }

    public record Item(
            long id, long authorId, String authorUsername, String authorNickname,
            String title, String summary, Long coverAssetId, String coverUrl, ArticleType type,
            ArticleStatus status, long viewCount, long likeCount, Instant createdAt,
            Instant updatedAt, String rejectionReason
    ) { }

    public record ReviewDetail(
            long id, long authorId, String authorUsername, String authorNickname,
            long authorSubmissionCount, long authorRejectedCount, String title, String summary,
            String bodyHtml, ArticleType type, ArticleStatus status, String visibility,
            String contentRating, long version, Instant createdAt, Instant updatedAt,
            String rejectionReason, Long coverAssetId, String coverUrl,
            List<String> tags, List<MediaItem> media, List<ReviewEvent> history,
            List<String> riskFlags
    ) { }

    public record MediaItem(
            long id, String role, String originalFilename, String mediaKind, String mimeType,
            long byteSize, String sha256, String status, Long durationMs, String previewUrl,
            String caption, boolean editable
    ) { }

    public record ReviewEvent(
            long id, long reviewerId, String reviewerName, String action, String fromStatus,
            String toStatus, String reasonCode, String reason, String internalNote, Instant createdAt
    ) { }

    /**
     * 管理仪表盘内容状态快照。
     *
     * <p>各状态由内容模块负责统计，管理模块只负责组合展示，避免管理端依赖
     * content schema 或复制状态口径。</p>
     */
    public record DashboardCounts(
            long totalContents,
            long pendingReviews,
            long publishedContents,
            long rejectedContents,
            long draftContents,
            long archivedContents
    ) { }
}
