package com.eypasoft.euframe.content.api.query;

import com.eypasoft.euframe.content.api.model.ArticleRevisionStatus;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import java.time.Instant;
import java.util.List;

public final class ContentAdministrationView {
    private ContentAdministrationView() { }

    /** 内容管理列表的一行。{@code revisionStatus}：作品有修订稿时它的状态，没有为 null */
    public record Item(
            @JsonSerialize(using = ToStringSerializer.class) long id,
            @JsonSerialize(using = ToStringSerializer.class) long authorId, String authorUsername, String authorNickname,
            String title, String summary, @JsonSerialize(using = ToStringSerializer.class) Long coverAssetId, String coverUrl,
            ArticleType type, ArticleStatus status, long viewCount, long likeCount, Instant createdAt,
            Instant updatedAt, String rejectionReason, ArticleRevisionStatus revisionStatus,
            Integer chapterCount, Integer wordCount
    ) {
        public Item(
                long id, long authorId, String authorUsername, String authorNickname,
                String title, String summary, Long coverAssetId, String coverUrl,
                ArticleType type, ArticleStatus status, long viewCount, long likeCount, Instant createdAt,
                Instant updatedAt, String rejectionReason, ArticleRevisionStatus revisionStatus
        ) {
            this(id, authorId, authorUsername, authorNickname, title, summary, coverAssetId, coverUrl,
                    type, status, viewCount, likeCount, createdAt, updatedAt, rejectionReason, revisionStatus,
                    null, null);
        }
    }

    /** 送审的是什么：作品本身（首次送审、驳回后重新送审），还是已发布作品的修订稿 */
    public enum ReviewSubject { SUBMISSION, REVISION }

    /**
     * 待审队列的一项，先提交的在前。
     *
     * @param title       修订稿送审时是修订稿里的标题，审核员看到的就是改后的样子
     * @param submittedAt 进入队列的时间：作品按最后一次提交，修订稿按修订稿的提交时间
     */
    public record QueueItem(
            @JsonSerialize(using = ToStringSerializer.class) long id, ReviewSubject subject, ArticleType type,
            String title, @JsonSerialize(using = ToStringSerializer.class) long authorId, String authorUsername,
            String authorNickname, String coverUrl, Instant submittedAt, long version,
            Integer chapterCount, Integer wordCount
    ) {
        public QueueItem(
                long id, ReviewSubject subject, ArticleType type,
                String title, long authorId, String authorUsername,
                String authorNickname, String coverUrl, Instant submittedAt, long version
        ) {
            this(id, subject, type, title, authorId, authorUsername, authorNickname, coverUrl, submittedAt, version,
                    null, null);
        }
    }

    /**
     * 审核台的一篇稿件。
     *
     * @param pending  现在等着审核的是什么；没有待审内容（已发布、草稿、已驳回）时为 null，审核员仍可下架或删除
     * @param revision 作品的修订稿；没有时为 null
     * @param current  作品当前的内容，与读者看到的详情同一结构（网盘链接带完整地址）；送审作品本身时就是送审的内容
     * @param proposed 修订稿里的作品；没有修订稿时为 null
     * @param media    作品当前引用的全部媒体（审核员修订、替换媒体时用）
     */
    public record ReviewDetail(
            @JsonSerialize(using = ToStringSerializer.class) long id, ArticleType type, ArticleStatus status,
            long version, Instant createdAt, Instant updatedAt, Instant publishedAt, String rejectionReason,
            ReviewAuthor author, ReviewSubject pending, RevisionState revision,
            ContentArticleDetailView current, ContentArticleDetailView proposed,
            List<MediaItem> media, List<ReviewEvent> history, List<String> riskFlags
    ) { }

    /** @param submissionCount 作者名下未删除的作品数；{@code rejectedCount} 其中处于驳回状态的 */
    public record ReviewAuthor(
            @JsonSerialize(using = ToStringSerializer.class) long id, String username, String nickname,
            long submissionCount, long rejectedCount
    ) { }

    public record RevisionState(
            ArticleRevisionStatus status, Instant submittedAt, Instant updatedAt, String rejectionReason
    ) { }

    /** 审核台按章加载的正文：作品当前的这一版（修订稿里改过的章节随详情下发） */
    public record ReviewChapter(
            @JsonSerialize(using = ToStringSerializer.class) long id, String title, String bodyHtml, int wordCount
    ) { }

    public record MediaItem(
            @JsonSerialize(using = ToStringSerializer.class) long id, String role, String originalFilename,
            String mediaKind, String mimeType, long byteSize, String sha256, String status, Long durationMs,
            String previewUrl, String caption, boolean editable
    ) { }

    /**
     * 一条审核记录。
     *
     * @param action   APPROVE、REJECT、REVISE（审核员修订）、TAKE_DOWN（下架退回）、DELETE
     * @param revision 这次操作针对的是修订稿（修订稿的通过、驳回），而不是作品本身；此时前后状态都是作品的，不变
     */
    public record ReviewEvent(
            @JsonSerialize(using = ToStringSerializer.class) long id,
            @JsonSerialize(using = ToStringSerializer.class) long reviewerId, String reviewerName, String action,
            String fromStatus, String toStatus, String reasonCode, String reason, String internalNote, Instant createdAt,
            boolean revision
    ) { }

    /**
     * 管理仪表盘内容状态快照。
     *
     * <p>各状态由内容模块负责统计，管理模块只负责组合展示，避免管理端依赖
     * content schema 或复制状态口径。{@code pendingReviews} 是整个待审队列（新投稿 + 修订稿）。</p>
     */
    public record DashboardCounts(
            long totalContents,
            long pendingReviews,
            long publishedContents,
            long rejectedContents,
            long draftContents,
            long archivedContents
    ) { }

    /**
     * 审核员修订稿件时的受控媒体库作用域：
     * <ul>
     *   <li>{@link #AUTHOR}：仅展示该稿件原作者名下可引用的作品级已就绪素材（排除私密草稿、私人主题壁纸与非作品域资源）；</li>
     *   <li>{@link #SELF}：展示当前审核员本人名下的已就绪素材。</li>
     * </ul>
     */
    public enum ReviewMediaScope { AUTHOR, SELF }

    /** 审核台受控媒体库单条摘要，字段结构与创作端媒体库保持一致并附加当前稿件占用标识。 */
    public record ReviewMediaLibraryItem(
            @JsonSerialize(using = ToStringSerializer.class) long id,
            String originalFilename,
            MediaKind kind,
            String mimeType,
            long byteSize,
            Integer width,
            Integer height,
            Long durationMs,
            MediaAssetStatus status,
            Instant createdAt,
            boolean previewable,
            boolean inUse,
            boolean usedInArticle
    ) { }

    /** 审核台受控媒体库游标分页结果。 */
    public record ReviewMediaLibraryPage(
            List<ReviewMediaLibraryItem> items,
            String nextCursor
    ) {
        public ReviewMediaLibraryPage {
            items = List.copyOf(items);
        }
    }
}
