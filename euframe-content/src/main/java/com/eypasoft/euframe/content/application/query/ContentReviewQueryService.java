package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.ContentArticleDetailView;

import com.eypasoft.euframe.content.api.query.ContentAdministrationView;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.api.ContentReviewQuery;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.port.out.ContentAdministrationPort;
import com.eypasoft.euframe.content.application.port.out.ContentArticleReader;
import com.eypasoft.euframe.content.application.port.out.LiteratureChapterReader;
import com.eypasoft.euframe.content.application.port.out.OwnedMediaAssetReader;
import com.eypasoft.euframe.content.api.model.ArticleRevisionStatus;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * 审核台读取。稿件的内容与读者看到的详情同一结构（审核员看得到网盘的完整地址），
 * 审核员按读者将来看到的内容预览；引用的文件取不到时只留 id，审核台照样打开并提示是哪一个。
 */
@Service
public class ContentReviewQueryService implements ContentReviewQuery {

    public static final int MAX_BATCH_CHAPTERS = 20;

    private final ContentAdministrationPort content;
    private final ContentArticleReader articles;
    private final ArticleRevisionPort revisions;
    private final ArticleDetailViewAssembler detailViews;
    private final ArticleRevisionViewAssembler revisionViews;
    private final LiteratureChapterReader chapters;
    private final OwnedMediaAssetReader mediaCatalog;

    public ContentReviewQueryService(
            ContentAdministrationPort content,
            ContentArticleReader articles,
            ArticleRevisionPort revisions,
            ArticleDetailViewAssembler detailViews,
            ArticleRevisionViewAssembler revisionViews,
            LiteratureChapterReader chapters
    ) {
        this(content, articles, revisions, detailViews, revisionViews, chapters, null);
    }

    @Autowired
    public ContentReviewQueryService(
            ContentAdministrationPort content,
            ContentArticleReader articles,
            ArticleRevisionPort revisions,
            ArticleDetailViewAssembler detailViews,
            ArticleRevisionViewAssembler revisionViews,
            LiteratureChapterReader chapters,
            OwnedMediaAssetReader mediaCatalog
    ) {
        this.content = content;
        this.articles = articles;
        this.revisions = revisions;
        this.detailViews = detailViews;
        this.revisionViews = revisionViews;
        this.chapters = chapters;
        this.mediaCatalog = mediaCatalog;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ContentAdministrationView.QueueItem> queue(int page, int size) {
        return queue(null, null, page, size);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ContentAdministrationView.QueueItem> queue(
            ArticleType type,
            ContentAdministrationView.ReviewSubject subject,
            int page,
            int size
    ) {
        return content.findReviewQueue(
                type,
                subject,
                new PageWindow(Math.max(0, page - 1), PageSizePolicy.BACKOFFICE.resolve(size))
        );
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ContentAdministrationView.ReviewDetail> detail(long articleId) {
        if (articleId <= 0) return Optional.empty();
        return content.findReviewRecord(articleId).flatMap(record -> articles.findById(articleId).map(article -> {
            Optional<ArticleRevisionPort.StoredRevision> revision = revisions.find(articleId);
            ContentArticleDetailView current = detailViews.assembleComplete(article);
            ContentArticleDetailView proposed = revision
                    .map(stored -> revisionViews.assemble(article, stored.content(), current.author(), stored.updatedAt()))
                    .orElse(null);
            ContentAdministrationView.ReviewSubject pending = pending(record.status(), revision);
            ContentArticleDetailView reviewed = pending == ContentAdministrationView.ReviewSubject.REVISION ? proposed : current;
            return new ContentAdministrationView.ReviewDetail(
                    record.id(), record.type(), record.status(), record.version(), record.createdAt(), record.updatedAt(),
                    record.publishedAt(), record.rejectionReason(), record.author(), pending,
                    revision.map(stored -> new ContentAdministrationView.RevisionState(
                            stored.status(), stored.submittedAt(), stored.updatedAt(), stored.rejectionReason()
                    )).orElse(null),
                    current, proposed, record.media(), record.history(), riskFlags(reviewed, record.media(), pending)
            );
        }));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ContentAdministrationView.ReviewChapter> chapter(long articleId, long chapterId) {
        if (articleId <= 0 || chapterId <= 0) return Optional.empty();
        return chapters.findBody(articleId, chapterId).map(row -> new ContentAdministrationView.ReviewChapter(
                Long.parseLong(row.chapter().id()), row.chapter().title(), row.chapter().bodyHtml(), row.chapter().wordCount()
        ));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ContentAdministrationView.ReviewChapter> chapters(long articleId, List<Long> chapterIds) {
        if (articleId <= 0 || chapterIds == null || chapterIds.isEmpty()) return List.of();
        List<Long> normalizedIds = chapterIds.stream()
                .filter(id -> id != null && id > 0)
                .distinct()
                .limit(MAX_BATCH_CHAPTERS)
                .toList();
        if (normalizedIds.isEmpty()) return List.of();
        return chapters.findBodies(articleId, normalizedIds).stream()
                .map(item -> new ContentAdministrationView.ReviewChapter(
                        Long.parseLong(item.id()), item.title(), item.bodyHtml(), item.wordCount()
                ))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ContentAdministrationView.ReviewMediaLibraryPage> mediaLibrary(
            long articleId,
            long reviewerId,
            ContentAdministrationView.ReviewMediaScope scope,
            List<MediaKind> kinds,
            String keyword,
            String cursor,
            int size
    ) {
        if (articleId <= 0) return Optional.empty();
        if (reviewerId <= 0) throw new BusinessException(401, "authentication required");
        if (size < 1 || size > 100) throw new BusinessException("size must be between 1 and 100");
        if (mediaCatalog == null) {
            return Optional.of(new ContentAdministrationView.ReviewMediaLibraryPage(List.of(), null));
        }
        return content.findReviewTarget(articleId).map(target -> {
            if (target.status() != ArticleStatus.IN_REVIEW && target.status() != ArticleStatus.PUBLISHED) {
                throw new BusinessException(409, "只有待审核或已发布稿件可以由审核员检索修订媒体库");
            }
            ContentAdministrationView.ReviewMediaScope effectiveScope =
                    scope == null ? ContentAdministrationView.ReviewMediaScope.AUTHOR : scope;
            long targetOwnerId = effectiveScope == ContentAdministrationView.ReviewMediaScope.SELF
                    ? reviewerId
                    : target.authorId();
            boolean authorWorkOnly = effectiveScope == ContentAdministrationView.ReviewMediaScope.AUTHOR;
            List<MediaKind> normalizedKinds = OwnedMediaAssetQueryService.normalizeKinds(kinds);
            String normalizedKeyword = OwnedMediaAssetQueryService.normalizeKeyword(keyword);
            String scopeKey = "review:" + articleId + ":" + effectiveScope.name() + ":" + targetOwnerId;
            OwnedMediaAssetReader.Cursor anchor = OwnedMediaAssetQueryService.decodeCatalogCursor(
                    cursor, scopeKey, normalizedKinds, MediaAssetStatus.READY, normalizedKeyword);
            List<OwnedMediaAssetReader.SummaryRow> fetched = mediaCatalog.findOwned(
                    new OwnedMediaAssetReader.Query(
                            targetOwnerId,
                            normalizedKinds,
                            MediaAssetStatus.READY,
                            normalizedKeyword,
                            articleId,
                            authorWorkOnly,
                            anchor,
                            size + 1));
            boolean hasMore = fetched.size() > size;
            List<OwnedMediaAssetReader.SummaryRow> rows = fetched.subList(0, Math.min(size, fetched.size()));
            List<ContentAdministrationView.ReviewMediaLibraryItem> items = rows.stream()
                    .map(row -> new ContentAdministrationView.ReviewMediaLibraryItem(
                            row.id(),
                            row.originalFilename(),
                            row.kind(),
                            row.mimeType(),
                            row.byteSize(),
                            row.width(),
                            row.height(),
                            row.durationMs(),
                            row.status(),
                            row.createdAt(),
                            OwnedMediaAssetQueryService.isPreviewable(row),
                            row.inUse(),
                            row.usedInArticle()))
                    .toList();
            String nextCursor = hasMore && !rows.isEmpty()
                    ? OwnedMediaAssetQueryService.encodeCatalogCursor(
                            scopeKey, normalizedKinds, MediaAssetStatus.READY, normalizedKeyword, rows.getLast())
                    : null;
            return new ContentAdministrationView.ReviewMediaLibraryPage(items, nextCursor);
        });
    }

    /** 审核的单位与作者提交的单位一致：送审的作品本身，或已发布作品送审的修订稿 */
    private static ContentAdministrationView.ReviewSubject pending(
            ArticleStatus status, Optional<ArticleRevisionPort.StoredRevision> revision
    ) {
        if (status == ArticleStatus.IN_REVIEW) return ContentAdministrationView.ReviewSubject.SUBMISSION;
        boolean revisionInReview = revision.map(stored -> stored.status() == ArticleRevisionStatus.IN_REVIEW).orElse(false);
        return status == ArticleStatus.PUBLISHED && revisionInReview ? ContentAdministrationView.ReviewSubject.REVISION : null;
    }

    /**
     * 给审核员的提示，按待审的那一份内容算（没有待审内容时按作品当前的内容）。只是提示——
     * 真正的拦截在通过时的校验：送审的作品查可发布的主媒体，修订稿整份再过一遍写入校验。
     */
    private static List<String> riskFlags(
            ContentArticleDetailView reviewed, List<ContentAdministrationView.MediaItem> media,
            ContentAdministrationView.ReviewSubject pending
    ) {
        List<String> flags = new ArrayList<>();
        switch (reviewed.content()) {
            case ContentArticleDetailView.VideoContentView video -> {
                if (video.episodes().isEmpty()) flags.add("MISSING_REQUIRED_MEDIA");
            }
            case ContentArticleDetailView.MusicContentView music -> {
                if (music.tracks().isEmpty()) flags.add("MISSING_REQUIRED_MEDIA");
            }
            case ContentArticleDetailView.GalleryContentView gallery -> {
                if (gallery.images().isEmpty()) flags.add("MISSING_REQUIRED_MEDIA");
            }
            // 游戏的资源也可以只是网盘链接，有链接就不算缺
            case ContentArticleDetailView.GameContentView game -> {
                if (game.releases().stream().allMatch(release -> release.packages().isEmpty() && release.links().isEmpty())) {
                    flags.add("MISSING_REQUIRED_MEDIA");
                }
            }
            case ContentArticleDetailView.LiteratureContentView literature -> {
                if (literature.chapters().isEmpty()) flags.add("NO_CHAPTER");
            }
        }
        // 作品当前的媒体登记还包括正文插图与附件；修订稿里的还没登记，只看它引用的那些
        boolean unavailableMedia = mediaSources(reviewed).anyMatch(source -> source.url() == null)
                || (pending != ContentAdministrationView.ReviewSubject.REVISION
                    && media.stream().anyMatch(item -> !"READY".equals(item.status())));
        if (unavailableMedia) flags.add("MEDIA_NOT_READY");
        if (reviewed.summary() == null || reviewed.summary().isBlank()) flags.add("EMPTY_SUMMARY");
        return List.copyOf(flags);
    }

    /** 视图里引用的全部媒体；已不可用的只剩 id、没有地址 */
    private static Stream<ContentArticleDetailView.MediaSourceView> mediaSources(ContentArticleDetailView view) {
        Stream<ContentArticleDetailView.MediaSourceView> typed = switch (view.content()) {
            case ContentArticleDetailView.VideoContentView video -> video.episodes().stream().flatMap(episode -> Stream.concat(
                    Stream.of(episode.source(), episode.poster()),
                    episode.subtitles().stream().map(ContentArticleDetailView.VideoSubtitleView::source)));
            case ContentArticleDetailView.MusicContentView music -> music.tracks().stream().flatMap(track -> Stream.concat(
                    Stream.of(track.source(), track.cover()),
                    track.lyrics().stream().map(ContentArticleDetailView.MusicLyricsView::source)));
            case ContentArticleDetailView.GalleryContentView gallery ->
                    gallery.images().stream().map(ContentArticleDetailView.GalleryImageView::source);
            case ContentArticleDetailView.GameContentView game -> game.releases().stream()
                    .flatMap(release -> release.packages().stream().map(ContentArticleDetailView.GamePackageView::source));
            case ContentArticleDetailView.LiteratureContentView ignored -> Stream.empty();
        };
        return Stream.concat(Stream.of(view.cover()), typed).filter(Objects::nonNull);
    }
}
