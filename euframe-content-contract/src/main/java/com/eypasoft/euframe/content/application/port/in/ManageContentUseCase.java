package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.application.query.ContentAdministrationView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentDownloadSettings;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.DownloadPolicy;

import java.time.LocalDate;
import java.util.List;

/**
 * 编辑、管理员对站上作品的处置。每个操作都带上审核员看到的作品版本，作者或别的审核员先改过就报冲突。
 * 审核结论、下架、删除都会以站内通知告诉作者（附审核员写的原因）。
 */
public interface ManageContentUseCase {
    /** @param keyword 标题模糊搜索；null/空白表示不筛选。 */
    PageResult<ContentAdministrationView.Item> list(ArticleStatus status, String keyword, int page, int size);

    default PageResult<ContentAdministrationView.Item> list(
            ArticleType type, ArticleStatus status, String keyword, int page, int size
    ) {
        return list(status, keyword, page, size);
    }

    /**
     * 审核现在待审的内容：送审的作品本身，或已发布作品的修订稿（由作品当前的情况决定，不用调用方指明）。
     * 修订稿通过即替换线上内容；驳回修订稿时线上版本不变。
     */
    void review(long articleId, ReviewDecision decision, String reasonCode, String reason,
                String internalNote, long expectedVersion, long reviewerId);

    /** 下架退回：已发布的作品撤下线，退回作者修改，作者改好后重新送审；原因必填 */
    void takeDown(long articleId, String reasonCode, String reason, String internalNote,
                  long expectedVersion, long reviewerId);

    /** 删除作品（任何状态），不可恢复；原因必填，会告诉作者 */
    void delete(long articleId, String reasonCode, String reason, String internalNote,
                long expectedVersion, long reviewerId);

    long revise(long articleId, ReviewRevision revision, long reviewerId);

    ContentAdministrationView.DashboardCounts dashboardCounts();

    enum ReviewDecision { APPROVE, REJECT }

    record ReviewRevision(String title, String summary, String bodyHtml, Long coverAssetId,
                          ContentRating rating, ArticleVisibility visibility,
                          List<String> tags, List<Long> taxonomyTermIds,
                          List<ReviewAttachment> attachments,
                          List<MediaReplacement> mediaReplacements,
                          List<ChapterRevision> chapters, GameMetadataRevision gameMetadata,
                          MusicMetadataRevision musicMetadata, String galleryLayout,
                          ContentDownloadSettings downloads,
                          List<GameLinkPolicyRevision> gameLinkPolicies,
                          String internalNote, long expectedVersion) {
        public ReviewRevision {
            chapters = chapters == null ? List.of() : List.copyOf(chapters);
            gameLinkPolicies = gameLinkPolicies == null ? List.of() : List.copyOf(gameLinkPolicies);
        }

        public ReviewRevision(String title, String summary, String bodyHtml, Long coverAssetId,
                              ContentRating rating,
                              List<String> tags, List<ReviewAttachment> attachments,
                              List<MediaReplacement> mediaReplacements,
                              List<ChapterRevision> chapters, GameMetadataRevision gameMetadata,
                              String internalNote, long expectedVersion) {
            this(title, summary, bodyHtml, coverAssetId, rating, null, tags, null, attachments, mediaReplacements,
                    chapters, gameMetadata, null, null, null, List.of(), internalNote, expectedVersion);
        }

        public ReviewRevision(String title, String summary, String bodyHtml, Long coverAssetId,
                              List<String> tags, List<ReviewAttachment> attachments,
                              List<MediaReplacement> mediaReplacements,
                              List<ChapterRevision> chapters, GameMetadataRevision gameMetadata,
                              String internalNote, long expectedVersion) {
            this(title, summary, bodyHtml, coverAssetId, null, tags, attachments, mediaReplacements,
                    chapters, gameMetadata, internalNote, expectedVersion);
        }

        public ReviewRevision(String title, String summary, String bodyHtml, Long coverAssetId,
                              List<String> tags, List<ReviewAttachment> attachments,
                              List<MediaReplacement> mediaReplacements, String internalNote,
                              long expectedVersion) {
            this(title, summary, bodyHtml, coverAssetId, null, tags, attachments, mediaReplacements,
                    List.of(), null, internalNote, expectedVersion);
        }
    }

    record ReviewAttachment(long assetId, String role, String caption) { }
    record MediaReplacement(long oldAssetId, long newAssetId) { }
    record ChapterRevision(long chapterId, String title, String bodyHtml) { }
    record GameMetadataRevision(String developer, String engine, LocalDate releaseDate) { }
    record MusicMetadataRevision(String albumTitle, String albumArtist, LocalDate releaseDate) { }
    record GameLinkPolicyRevision(long linkId, DownloadPolicy downloadPolicy) { }
}
