package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.utils.SensitiveWordMatcher;
import com.eypasoft.euframe.content.api.ManageContentUseCase;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.port.out.ContentAdministrationPort;
import com.eypasoft.euframe.content.application.port.out.ContentReviewNotificationPort;
import com.eypasoft.euframe.content.application.port.out.LiteratureChapterReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.api.query.ContentAdministrationView;
import com.eypasoft.euframe.content.api.model.ArticleRevisionStatus;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentDownloadSettings;
import com.eypasoft.euframe.content.domain.model.GalleryLayout;
import com.eypasoft.euframe.content.domain.model.LiteratureWordCount;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheConfig;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 审核员对作品的处置：审核送审的作品或修订稿、下架退回、删除、审核员修订。
 *
 * <p>每个操作都先核对审核员看到的版本：作者在审核期间又保存过（作品与修订稿共用一个版本号）、
 * 或别的审核员先处理了，都报冲突让审核员刷新。结论落库后，作者会收到一条附原因的站内通知。</p>
 */
@Service
@CacheConfig(cacheResolver = "revisionCacheResolver")
public class ContentAdministrationService implements ManageContentUseCase {

    private static final int MAX_DOWNLOAD_RESOURCES = 1000;

    private final ContentAdministrationPort content;
    private final ArticleRevisionPort revisions;
    private final ArticleRevisionApplier revisionApplier;
    private final RichTextSanitizerPort sanitizer;
    private final ContentReviewNotificationPort notifications;
    private final TaxonomyCatalogPort taxonomyCatalog;
    private final LiteratureChapterReader chapterReader;
    private final MediaAssetReader assetReader;
    private final RuntimeSettingsProvider runtimeSettings;
    private final VideoContentPreparer videoPreparer = new VideoContentPreparer();
    private final MusicContentPreparer musicPreparer = new MusicContentPreparer();
    private final GalleryContentPreparer galleryPreparer = new GalleryContentPreparer();
    private final GameContentPreparer gamePreparer;

    @Autowired
    public ContentAdministrationService(
            ContentAdministrationPort content,
            ArticleRevisionPort revisions,
            ArticleRevisionApplier revisionApplier,
            RichTextSanitizerPort sanitizer,
            ContentReviewNotificationPort notifications,
            TaxonomyCatalogPort taxonomyCatalog,
            LiteratureChapterReader chapterReader,
            MediaAssetReader assetReader,
            RuntimeSettingsProvider runtimeSettings
    ) {
        this.content = content;
        this.revisions = revisions;
        this.revisionApplier = revisionApplier;
        this.sanitizer = sanitizer;
        this.notifications = notifications;
        this.taxonomyCatalog = taxonomyCatalog;
        this.chapterReader = chapterReader;
        this.assetReader = assetReader;
        this.runtimeSettings = runtimeSettings;
        this.gamePreparer = runtimeSettings == null ? null : new GameContentPreparer(runtimeSettings);
    }

    public ContentAdministrationService(
            ContentAdministrationPort content,
            ArticleRevisionPort revisions,
            ArticleRevisionApplier revisionApplier,
            RichTextSanitizerPort sanitizer,
            ContentReviewNotificationPort notifications,
            TaxonomyCatalogPort taxonomyCatalog,
            LiteratureChapterReader chapterReader
    ) {
        this(content, revisions, revisionApplier, sanitizer, notifications, taxonomyCatalog, chapterReader, null, null);
    }

    public ContentAdministrationService(
            ContentAdministrationPort content,
            ArticleRevisionPort revisions,
            ArticleRevisionApplier revisionApplier,
            RichTextSanitizerPort sanitizer,
            ContentReviewNotificationPort notifications,
            TaxonomyCatalogPort taxonomyCatalog
    ) {
        this(content, revisions, revisionApplier, sanitizer, notifications, taxonomyCatalog, null, null, null);
    }

    ContentAdministrationService(
            ContentAdministrationPort content,
            ArticleRevisionPort revisions,
            ArticleRevisionApplier revisionApplier,
            RichTextSanitizerPort sanitizer,
            ContentReviewNotificationPort notifications
    ) {
        this(content, revisions, revisionApplier, sanitizer, notifications, null, null, null, null);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ContentAdministrationView.Item> list(ArticleStatus status, String keyword, int page, int size) {
        return list(null, status, keyword, page, size);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ContentAdministrationView.Item> list(
            ArticleType type, ArticleStatus status, String keyword, int page, int size
    ) {
        return content.find(
                type, status, keyword, PageSizePolicy.BACKOFFICE.fromOneBased(page, size)
        );
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = "content-article", key = "#articleId"),
            @CacheEvict(cacheNames = "content-feed", allEntries = true)
    })
    public void review(long articleId, ReviewDecision decision, String reasonCode, String reason,
                       String internalNote, long expectedVersion, long reviewerId) {
        ContentAdministrationPort.ReviewTarget target = requireTarget(articleId, expectedVersion);
        String code = ReviewInputRules.reasonCode(reasonCode, decision);
        String rejection = decision == ReviewDecision.REJECT ? ReviewInputRules.requireReason(reason) : null;
        String note = ReviewInputRules.truncated(internalNote, ReviewInputRules.MAX_NOTE_LENGTH);
        if (target.status() == ArticleStatus.IN_REVIEW) {
            reviewSubmission(target, decision, code, rejection, note, reviewerId);
        } else if (target.status() == ArticleStatus.PUBLISHED && target.revisionStatus() == ArticleRevisionStatus.IN_REVIEW) {
            reviewRevision(target, decision, code, rejection, note, reviewerId);
        } else {
            throw new BusinessException(409, "这篇稿件现在没有待审核的内容，请刷新后重试");
        }
    }

    private void reviewSubmission(ContentAdministrationPort.ReviewTarget target, ReviewDecision decision,
                                  String code, String rejection, String note, long reviewerId) {
        boolean approve = decision == ReviewDecision.APPROVE;
        ArticleStatus next = approve ? ArticleStatus.PUBLISHED : ArticleStatus.REJECTED;
        if (approve && !content.hasPublishableMedia(target.id(), target.type())) {
            throw new BusinessException(target.type() == ArticleType.LITERATURE
                    ? "这部小说还没有章节，不能通过" : "内容缺少可发布的有效媒体文件");
        }
        if (content.updateReview(target.id(), next, rejection, reviewerId, target.version()) != 1) {
            throw changedDuringReview();
        }
        content.appendReviewEvent(target.id(), reviewerId, decision.name(), ArticleStatus.IN_REVIEW, next,
                code, rejection, note, false);
        notifyAuthor(target, target.title(), approve
                ? ContentReviewNotificationPort.Outcome.APPROVED : ContentReviewNotificationPort.Outcome.REJECTED, rejection);
    }

    /** 修订稿的结论不改作品的状态：通过即替换线上内容，驳回则线上版本照旧 */
    private void reviewRevision(ContentAdministrationPort.ReviewTarget target, ReviewDecision decision,
                                String code, String rejection, String note, long reviewerId) {
        if (decision == ReviewDecision.APPROVE) {
            String title = revisionApplier.apply(target.id(), target.version());
            content.appendReviewEvent(target.id(), reviewerId, decision.name(), ArticleStatus.PUBLISHED,
                    ArticleStatus.PUBLISHED, null, null, note, true);
            notifyAuthor(target, title, ContentReviewNotificationPort.Outcome.REVISION_APPROVED, null);
            return;
        }
        revisions.reject(target.id(), rejection, target.version()).orElseThrow(ContentAdministrationService::changedDuringReview);
        content.appendReviewEvent(target.id(), reviewerId, decision.name(), ArticleStatus.PUBLISHED,
                ArticleStatus.PUBLISHED, code, rejection, note, true);
        notifyAuthor(target, target.title(), ContentReviewNotificationPort.Outcome.REVISION_REJECTED, rejection);
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = "content-article", key = "#articleId"),
            @CacheEvict(cacheNames = "content-feed", allEntries = true)
    })
    public void takeDown(long articleId, String reasonCode, String reason, String internalNote,
                         long expectedVersion, long reviewerId) {
        ContentAdministrationPort.ReviewTarget target = requireTarget(articleId, expectedVersion);
        if (target.status() != ArticleStatus.PUBLISHED) throw new BusinessException(409, "只有已发布的作品可以下架");
        String code = ReviewInputRules.requireReasonCode(reasonCode);
        String rejection = ReviewInputRules.requireReason(reason);
        if (content.takeDown(articleId, rejection, reviewerId, expectedVersion) != 1) throw changedDuringReview();
        // 修订稿留给作者接着改：作品重新送审时它就是送审的内容
        revisions.withdrawFromReview(articleId);
        content.appendReviewEvent(articleId, reviewerId, "TAKE_DOWN", ArticleStatus.PUBLISHED, ArticleStatus.REJECTED,
                code, rejection, ReviewInputRules.truncated(internalNote, ReviewInputRules.MAX_NOTE_LENGTH), false);
        notifyAuthor(target, target.title(), ContentReviewNotificationPort.Outcome.TAKEN_DOWN, rejection);
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = "content-article", key = "#articleId"),
            @CacheEvict(cacheNames = "content-feed", allEntries = true)
    })
    public void delete(long articleId, String reasonCode, String reason, String internalNote,
                       long expectedVersion, long reviewerId) {
        ContentAdministrationPort.ReviewTarget target = requireTarget(articleId, expectedVersion);
        String code = ReviewInputRules.requireReasonCode(reasonCode);
        String rejection = ReviewInputRules.requireReason(reason);
        if (content.softDelete(articleId, expectedVersion) != 1) throw changedDuringReview();
        revisions.delete(articleId);
        content.appendReviewEvent(articleId, reviewerId, "DELETE", target.status(), target.status(),
                code, rejection, ReviewInputRules.truncated(internalNote, ReviewInputRules.MAX_NOTE_LENGTH), false);
        notifyAuthor(target, target.title(), ContentReviewNotificationPort.Outcome.DELETED, rejection);
    }

    private ContentAdministrationPort.ReviewTarget requireTarget(long articleId, long expectedVersion) {
        ContentAdministrationPort.ReviewTarget target = content.findReviewTarget(articleId)
                .orElseThrow(() -> new BusinessException(404, "目标内容不存在或已删除"));
        if (target.version() != expectedVersion) {
            throw new BusinessException(409, "稿件已被修改或由其他审核员处理，请刷新后重试");
        }
        return target;
    }

    private void notifyAuthor(ContentAdministrationPort.ReviewTarget target, String title,
                              ContentReviewNotificationPort.Outcome outcome, String reason) {
        notifications.publish(new ContentReviewNotificationPort.ReviewNotice(
                target.authorId(), target.id(), target.type(), title, outcome, reason
        ));
    }

    private static BusinessException changedDuringReview() {
        return new BusinessException(409, "内容在审核期间已发生变化，请刷新后重试");
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = "content-article", key = "#articleId"),
            @CacheEvict(cacheNames = "content-feed", allEntries = true)
    })
    public long revise(long articleId, ReviewRevision revision, long reviewerId) {
        if (revision == null) throw new BusinessException("修订内容不能为空");
        ContentAdministrationPort.ReviewTarget target = content.findReviewTarget(articleId)
                .orElseThrow(() -> new BusinessException(404, "目标内容不存在或已删除"));
        if (target.status() != ArticleStatus.IN_REVIEW && target.status() != ArticleStatus.PUBLISHED)
            throw new BusinessException(409, "只有待审核或已发布稿件可以由审核员修订");
        if (target.version() != revision.expectedVersion())
            throw new BusinessException(409, "稿件已被修改，请刷新后重试");
        boolean editingPendingRevision = target.status() == ArticleStatus.PUBLISHED
                && target.revisionStatus() == ArticleRevisionStatus.IN_REVIEW;
        ArticleRevisionPort.StoredRevision storedRevision = editingPendingRevision
                ? revisions.find(articleId)
                        .filter(stored -> stored.status() == ArticleRevisionStatus.IN_REVIEW)
                        .orElseThrow(() -> new BusinessException(409, "这部作品的待审修订稿已发生变化，请刷新后重试"))
                : null;
        Set<Long> storedRevisionAssets = storedRevision == null
                ? Set.of()
                : ArticleRevisionContent.referencedAssetIds(storedRevision.content(), sanitizer);

        validateTypedRevisionScope(target.type(), revision);

        String title = ReviewInputRules.truncated(revision.title(), 200);
        if (title == null) throw new BusinessException("标题不能为空");
        String summary = ReviewInputRules.truncated(revision.summary(), 500);
        String note = ReviewInputRules.truncated(revision.internalNote(), ReviewInputRules.MAX_NOTE_LENGTH);
        if (note == null) throw new BusinessException("审核员修订必须填写内部说明");

        List<String> tags = normalizeTags(revision.tags());
        List<ContentArticleWriteModel.TaxonomyAssignment> taxonomy = revision.taxonomyTermIds() == null
                ? null
                : TaxonomyAssignmentResolver.resolve(taxonomyCatalog, target.type(), revision.taxonomyTermIds());

        String bodyHtml = sanitizer.sanitize(revision.bodyHtml());
        RichTextSanitizerPort.EmbeddedImages embeddedBodyImages = sanitizer.embeddedImages(bodyHtml);
        if (embeddedBodyImages == null) {
            embeddedBodyImages = RichTextSanitizerPort.EmbeddedImages.NONE;
        }
        List<Long> bodyImages = embeddedBodyImages.siteAssetIds();

        GameMetadataRevision gameMetadata = revision.gameMetadata();
        String gameDeveloper = gameMetadata == null ? null : ReviewInputRules.truncated(gameMetadata.developer(), 200);
        String gameEngine = gameMetadata == null ? null : ReviewInputRules.truncated(gameMetadata.engine(), 100);
        MusicMetadataRevision musicMetadata = revision.musicMetadata();
        String albumTitle = musicMetadata == null ? null : ReviewInputRules.truncated(musicMetadata.albumTitle(), 200);
        String albumArtist = musicMetadata == null ? null : ReviewInputRules.truncated(musicMetadata.albumArtist(), 200);
        GalleryLayout galleryLayout = parseGalleryLayout(revision.galleryLayout(), target.type());

        PreparedPendingLiterature preparedPendingLiterature = null;
        Set<Long> removedChapterIds = Set.of();
        List<ContentAdministrationPort.RevisedChapter> revisedChapters = List.of();
        List<Long> chapterImageIds = List.of();
        if (editingPendingRevision) {
            if (storedRevision.content().content() instanceof CreateContentArticleCommand.LiteratureCommand literature) {
                preparedPendingLiterature = preparePendingLiteratureChapters(
                        articleId, target.type(), literature,
                        revision.chapters(), revision.removedChapterIds(), revision.removedChapterPositions()
                );
                chapterImageIds = preparedPendingLiterature.chapterImageIds();
            }
        } else {
            if (!revision.removedChapterPositions().isEmpty()) {
                throw new BusinessException("线上或首发作品章节必须通过章节 ID 移除");
            }
            removedChapterIds = normalizeRemovedChapterIds(target.type(), revision.removedChapterIds());
            revisedChapters = normalizeChapters(target.type(), revision.chapters(), removedChapterIds);
            if (!revisedChapters.isEmpty()) {
                List<Long> collected = new ArrayList<>();
                for (ContentAdministrationPort.RevisedChapter chapter : revisedChapters) {
                    collected.addAll(chapter.imageAssetIds());
                }
                chapterImageIds = collected;
            }
        }

        validateReviewImages(articleId, reviewerId, revision.coverAssetId(), bodyImages, chapterImageIds, storedRevisionAssets);

        PreparedStructuredRevision structured = prepareStructuredRevision(
                articleId, target.authorId(), reviewerId, revision, embeddedBodyImages,
                storedRevisionAssets, gameMetadata, gameDeveloper, gameEngine,
                musicMetadata, albumTitle, albumArtist, galleryLayout
        );

        ContentDownloadSettings downloads = normalizeDownloads(
                articleId, reviewerId, revision.downloads(), structured.validatedAssetIds(), storedRevisionAssets
        );

        if (editingPendingRevision) {
            CreateContentArticleCommand updatedRevision = mergeIntoPendingRevision(
                    target.type(), storedRevision.content(),
                    title, summary, bodyHtml, revision.coverAssetId(), revision.rating(), revision.visibility(),
                    tags, taxonomy, downloads, structured, preparedPendingLiterature,
                    revision.chapters(), revision.removedChapterIds(), revision.removedChapterPositions(),
                    gameMetadata, gameDeveloper, gameEngine,
                    musicMetadata, albumTitle, albumArtist, galleryLayout
            );
            long nextVersion = revisions.updateInReview(articleId, revision.expectedVersion(), updatedRevision)
                    .orElseThrow(() -> new BusinessException(409, "内容在修订期间已发生变化，请刷新后重试"));
            content.appendReviewEvent(articleId, reviewerId, "REVISE", target.status(),
                    target.status(), "MODERATOR_REVISION", null, note, true);
            return nextVersion;
        }

        if (content.updateReviewRevision(articleId, title, summary, bodyHtml,
                revision.coverAssetId(), revision.rating(), revision.expectedVersion()) != 1) {
            throw new BusinessException(409, "内容在修订期间已发生变化，请刷新后重试");
        }
        if (revision.visibility() != null) {
            content.updateReviewVisibility(articleId, revision.visibility());
        }
        content.replaceReviewTags(articleId, tags);
        if (taxonomy != null) {
            content.replaceReviewTaxonomy(articleId, target.type(), taxonomy);
        }
        content.replaceBodyImages(articleId, bodyImages);

        if (structured.videoWriteModel() != null) {
            content.replaceReviewVideoContent(articleId, structured.videoWriteModel());
        }
        if (structured.musicWriteModel() != null) {
            content.replaceReviewMusicTracks(articleId, structured.musicWriteModel().tracks());
        }
        if (structured.galleryWriteModel() != null) {
            content.replaceReviewGalleryImages(articleId, structured.galleryWriteModel().images());
        }
        if (structured.gameWriteModel() != null) {
            content.replaceReviewGameReleases(articleId, structured.gameWriteModel().releases());
        }
        if (structured.gameMediaWriteModels() != null) {
            content.replaceReviewGameMedia(articleId, structured.gameMediaWriteModels());
        }
        if (!removedChapterIds.isEmpty()) {
            content.removeReviewLiteratureChapters(articleId, removedChapterIds);
        }
        if (!revisedChapters.isEmpty()) {
            content.updateReviewLiteratureChapters(articleId, revisedChapters);
        }
        if (gameMetadata != null) {
            content.updateReviewGameMetadata(articleId, gameDeveloper, gameEngine, gameMetadata.releaseDate());
        }
        if (musicMetadata != null) {
            content.updateReviewMusicMetadata(articleId, albumTitle, albumArtist, musicMetadata.releaseDate());
        }
        if (galleryLayout != null) {
            content.updateReviewGalleryLayout(articleId, galleryLayout);
        }
        if (downloads != null) {
            content.updateReviewDownloads(articleId, downloads);
        }
        if (target.revisionStatus() != null) {
            revisions.delete(articleId);
        }
        content.appendReviewEvent(articleId, reviewerId, "REVISE", target.status(),
                target.status(), "MODERATOR_REVISION", null, note, false);
        return revision.expectedVersion() + 1;
    }

    private static void validateTypedRevisionScope(ArticleType articleType, ReviewRevision revision) {
        if (revision.gameMetadata() != null && articleType != ArticleType.GAME) {
            throw new BusinessException("只有游戏稿件支持修订游戏规格信息");
        }
        if (revision.musicMetadata() != null && articleType != ArticleType.MUSIC) {
            throw new BusinessException("只有音乐稿件支持修订专辑信息");
        }
        if (revision.videoEpisodes() != null && articleType != ArticleType.VIDEO) {
            throw new BusinessException("只有视频稿件支持修订分集与字幕");
        }
        if (revision.musicTracks() != null && articleType != ArticleType.MUSIC) {
            throw new BusinessException("只有音乐稿件支持修订曲目与歌词");
        }
        if (revision.galleryImages() != null && articleType != ArticleType.GALLERY) {
            throw new BusinessException("只有图集稿件支持修订图集图片");
        }
        if ((revision.gameReleases() != null || revision.gameMedia() != null) && articleType != ArticleType.GAME) {
            throw new BusinessException("只有游戏稿件支持修订发行版本与展示媒体");
        }
    }

    private record PreparedStructuredRevision(
            CreateContentArticleCommand.VideoCommand videoCommand,
            ContentArticleWriteModel.VideoWriteModel videoWriteModel,
            CreateContentArticleCommand.MusicCommand musicCommand,
            ContentArticleWriteModel.MusicWriteModel musicWriteModel,
            CreateContentArticleCommand.GalleryCommand galleryCommand,
            ContentArticleWriteModel.GalleryWriteModel galleryWriteModel,
            CreateContentArticleCommand.GameCommand gameCommand,
            ContentArticleWriteModel.GameWriteModel gameWriteModel,
            List<CreateContentArticleCommand.GameMediaCommand> gameMediaCommands,
            List<ContentArticleWriteModel.GameMediaWriteModel> gameMediaWriteModels,
            Set<Long> validatedAssetIds
    ) {
        static final PreparedStructuredRevision EMPTY = new PreparedStructuredRevision(
                null, null, null, null, null, null, null, null, null, null, Set.of()
        );
    }

    private PreparedStructuredRevision prepareStructuredRevision(
            long articleId,
            long authorId,
            long reviewerId,
            ReviewRevision revision,
            RichTextSanitizerPort.EmbeddedImages bodyImages,
            Set<Long> storedRevisionAssets,
            GameMetadataRevision gameMetadata,
            String gameDeveloper,
            String gameEngine,
            MusicMetadataRevision musicMetadata,
            String albumTitle,
            String albumArtist,
            GalleryLayout galleryLayout
    ) {
        boolean hasStructured = revision.videoEpisodes() != null
                || revision.musicTracks() != null
                || revision.galleryImages() != null
                || revision.gameReleases() != null
                || revision.gameMedia() != null;
        if (!hasStructured) {
            return PreparedStructuredRevision.EMPTY;
        }
        if (assetReader == null) {
            throw new IllegalStateException("MediaAssetReader is required for structured media revisions");
        }

        CreateContentArticleCommand.VideoCommand videoCmd = revision.videoEpisodes() == null
                ? null
                : new CreateContentArticleCommand.VideoCommand(
                        revision.videoEpisodes().stream().map(ep -> {
                            if (ep == null) throw new BusinessException("视频分集参数无效");
                            return new CreateContentArticleCommand.VideoEpisodeCommand(
                                    ep.episodeId(),
                                    ep.title(),
                                    ep.position(),
                                    ep.videoAssetId(),
                                    ep.posterAssetId(),
                                    ep.subtitles().stream().map(sub -> {
                                        if (sub == null) throw new BusinessException("视频字幕参数无效");
                                        return new CreateContentArticleCommand.VideoSubtitleCommand(
                                                sub.subtitleId(),
                                                sub.assetId(),
                                                sub.languageTag(),
                                                sub.label(),
                                                sub.format(),
                                                sub.defaultSubtitle(),
                                                sub.position()
                                        );
                                    }).toList()
                            );
                        }).toList()
                );

        CreateContentArticleCommand.MusicCommand musicCmd = revision.musicTracks() == null
                ? null
                : new CreateContentArticleCommand.MusicCommand(
                        albumTitle,
                        albumArtist,
                        musicMetadata == null ? null : musicMetadata.releaseDate(),
                        revision.musicTracks().stream().map(track -> {
                            if (track == null) throw new BusinessException("音乐曲目参数无效");
                            return new CreateContentArticleCommand.MusicTrackCommand(
                                    track.trackId(),
                                    track.title(),
                                    track.artist(),
                                    track.discNumber(),
                                    track.trackNumber(),
                                    track.position(),
                                    track.audioAssetId(),
                                    track.coverAssetId(),
                                    track.lyrics().stream().map(lyr -> {
                                        if (lyr == null) throw new BusinessException("曲目歌词参数无效");
                                        return new CreateContentArticleCommand.MusicLyricsCommand(
                                                lyr.lyricsId(),
                                                lyr.languageTag(),
                                                lyr.format(),
                                                lyr.contentText(),
                                                lyr.sourceAssetId(),
                                                lyr.offsetMs(),
                                                lyr.defaultLyrics()
                                        );
                                    }).toList()
                            );
                        }).toList()
                );

        CreateContentArticleCommand.GalleryCommand galleryCmd = revision.galleryImages() == null
                ? null
                : new CreateContentArticleCommand.GalleryCommand(
                        galleryLayout,
                        revision.galleryImages().stream().map(img -> {
                            if (img == null) throw new BusinessException("图集图片参数无效");
                            return new CreateContentArticleCommand.GalleryImageCommand(
                                    img.imageId(),
                                    img.imageAssetId(),
                                    img.position(),
                                    img.title(),
                                    img.caption(),
                                    img.altText()
                            );
                        }).toList()
                );

        List<CreateContentArticleCommand.GameMediaCommand> gameMediaCmds = revision.gameMedia() == null
                ? null
                : revision.gameMedia().stream().map(item -> {
                    if (item == null) throw new BusinessException("游戏展示媒体参数无效");
                    return new CreateContentArticleCommand.GameMediaCommand(
                            item.assetId(), item.position(), item.label()
                    );
                }).toList();

        CreateContentArticleCommand.GameCommand gameCmd = revision.gameReleases() == null
                ? null
                : new CreateContentArticleCommand.GameCommand(
                        gameDeveloper,
                        gameEngine,
                        gameMetadata == null ? null : gameMetadata.releaseDate(),
                        revision.gameReleases().stream().map(rel -> {
                            if (rel == null) throw new BusinessException("游戏发行版本参数无效");
                            return new CreateContentArticleCommand.GameReleaseCommand(
                                    rel.releaseId(),
                                    rel.versionName(),
                                    rel.releaseDate(),
                                    rel.notes(),
                                    rel.position(),
                                    rel.packages().stream().map(pkg -> {
                                        if (pkg == null) throw new BusinessException("游戏安装包参数无效");
                                        return new CreateContentArticleCommand.GamePackageCommand(
                                                pkg.packageId(),
                                                pkg.assetId(),
                                                pkg.label(),
                                                pkg.platform(),
                                                pkg.architecture(),
                                                pkg.position()
                                        );
                                    }).toList(),
                                    rel.links().stream().map(link -> {
                                        if (link == null || link.downloadPolicy() == null) {
                                            throw new BusinessException("游戏网盘链接参数无效");
                                        }
                                        return new CreateContentArticleCommand.GameDownloadLinkCommand(
                                                link.linkId(),
                                                link.label(),
                                                link.url(),
                                                link.extractionCode(),
                                                link.platform(),
                                                link.position(),
                                                link.downloadPolicy()
                                        );
                                    }).toList()
                            );
                        }).toList(),
                        gameMediaCmds
                );

        Set<Long> assetIds = new LinkedHashSet<>();
        if (videoCmd != null) videoPreparer.collectAssetIds(videoCmd, assetIds);
        if (musicCmd != null) musicPreparer.collectAssetIds(musicCmd, assetIds);
        if (galleryCmd != null) galleryPreparer.collectAssetIds(galleryCmd, assetIds);
        if (gameCmd != null) gamePreparerForUse().collectAssetIds(gameCmd, assetIds);
        else if (gameMediaCmds != null) {
            gameMediaCmds.forEach(item -> ReferencedAssets.collect(assetIds, item.assetId()));
        }

        if (runtimeSettings != null) {
            SensitiveWordMatcher matcher = SensitiveWordMatcher.of(runtimeSettings);
            if (!matcher.isEmpty()) {
                checkStructuredSensitiveWords(videoCmd, musicCmd, galleryCmd, gameCmd, gameMediaCmds, matcher);
            }
        }

        Set<Long> retainedAssets = new LinkedHashSet<>(content.findReferencedAssetIds(articleId));
        retainedAssets.addAll(storedRevisionAssets);
        ReferencedAssets referencedAssets = new ReferencedAssets(
                assetIds.isEmpty() ? Map.of() : assetReader.findAllById(assetIds),
                Set.of(authorId, reviewerId),
                retainedAssets
        );
        ContentPreparation preparation = new ContentPreparation(true, true, referencedAssets, bodyImages);

        ContentArticleWriteModel.VideoWriteModel videoWrite = videoCmd == null
                ? null
                : videoPreparer.prepare(videoCmd, preparation);
        ContentArticleWriteModel.MusicWriteModel musicWrite = musicCmd == null
                ? null
                : musicPreparer.prepare(musicCmd, preparation);
        ContentArticleWriteModel.GalleryWriteModel galleryWrite = galleryCmd == null
                ? null
                : galleryPreparer.prepare(galleryCmd, preparation);
        ContentArticleWriteModel.GameWriteModel gameWrite = gameCmd == null
                ? null
                : gamePreparerForUse().prepare(gameCmd, preparation);
        List<ContentArticleWriteModel.GameMediaWriteModel> gameMediaWrite = gameWrite != null
                ? gameWrite.media()
                : (gameMediaCmds == null ? null : gamePreparerForUse().prepareMedia(gameMediaCmds, preparation));

        return new PreparedStructuredRevision(
                videoCmd,
                videoWrite,
                musicCmd,
                musicWrite,
                galleryCmd,
                galleryWrite,
                gameCmd,
                gameWrite,
                gameMediaCmds,
                gameMediaWrite,
                Set.copyOf(assetIds)
        );
    }

    private GameContentPreparer gamePreparerForUse() {
        if (gamePreparer == null) {
            throw new IllegalStateException("RuntimeSettingsProvider is required for game content revisions");
        }
        return gamePreparer;
    }

    private static void checkStructuredSensitiveWords(
            CreateContentArticleCommand.VideoCommand videoCmd,
            CreateContentArticleCommand.MusicCommand musicCmd,
            CreateContentArticleCommand.GalleryCommand galleryCmd,
            CreateContentArticleCommand.GameCommand gameCmd,
            List<CreateContentArticleCommand.GameMediaCommand> gameMediaCmds,
            SensitiveWordMatcher matcher
    ) {
        if (videoCmd != null) {
            for (var ep : videoCmd.episodes()) {
                matcher.requireClean(ep.title(), "分集标题");
                for (var sub : ep.subtitles()) {
                    matcher.requireClean(sub.label(), "字幕标签");
                }
            }
        }
        if (musicCmd != null) {
            for (var track : musicCmd.tracks()) {
                matcher.requireClean(track.title(), "曲目标题");
                matcher.requireClean(track.artist(), "曲目艺人");
                for (var lyr : track.lyrics()) {
                    matcher.requireClean(lyr.contentText(), "歌词正文");
                }
            }
        }
        if (galleryCmd != null) {
            for (var img : galleryCmd.images()) {
                matcher.requireClean(img.title(), "图片标题");
                matcher.requireClean(img.caption(), "图片说明");
                matcher.requireClean(img.altText(), "图片替代文本");
            }
        }
        if (gameCmd != null) {
            for (var rel : gameCmd.releases()) {
                matcher.requireClean(rel.versionName(), "版本名称");
                matcher.requireClean(rel.notes(), "版本说明");
                for (var pkg : rel.packages()) {
                    matcher.requireClean(pkg.label(), "安装包标签");
                }
                for (var link : rel.links()) {
                    matcher.requireClean(link.label(), "下载链接标签");
                }
            }
        }
        if (gameMediaCmds != null) {
            for (var mediaItem : gameMediaCmds) {
                matcher.requireClean(mediaItem.label(), "宣传素材说明");
            }
        }
    }

    private void validateReviewImages(
            long articleId,
            long reviewerId,
            Long coverAssetId,
            List<Long> bodyImages,
            List<Long> chapterImages,
            Set<Long> storedRevisionAssets
    ) {
        Set<Long> candidateImageIds = new LinkedHashSet<>();
        if (coverAssetId != null && !storedRevisionAssets.contains(coverAssetId)) {
            candidateImageIds.add(coverAssetId);
        }
        for (long assetId : bodyImages) {
            if (!storedRevisionAssets.contains(assetId)) {
                candidateImageIds.add(assetId);
            }
        }
        for (long assetId : chapterImages) {
            if (!storedRevisionAssets.contains(assetId)) {
                candidateImageIds.add(assetId);
            }
        }
        Set<Long> usableImages = candidateImageIds.isEmpty()
                ? Set.of()
                : content.findUsableReviewImageIds(articleId, candidateImageIds, reviewerId);
        if (usableImages == null) {
            usableImages = Set.of();
        }
        if (coverAssetId != null
                && !storedRevisionAssets.contains(coverAssetId)
                && !usableImages.contains(coverAssetId)) {
            throw new BusinessException("封面必须是作者或当前审核员上传的可用图片");
        }
        for (long assetId : bodyImages) {
            if (!storedRevisionAssets.contains(assetId) && !usableImages.contains(assetId)) {
                throw new BusinessException("正文图片必须是作者或当前审核员上传的可用图片");
            }
        }
        for (long assetId : chapterImages) {
            if (!storedRevisionAssets.contains(assetId) && !usableImages.contains(assetId)) {
                throw new BusinessException("章节插图必须是作者或当前审核员上传的可用图片");
            }
        }
    }

    private record PreparedPendingLiterature(
            CreateContentArticleCommand.LiteratureCommand command,
            List<Long> chapterImageIds
    ) { }

    private CreateContentArticleCommand mergeIntoPendingRevision(
            ArticleType type,
            CreateContentArticleCommand base,
            String title,
            String summary,
            String sanitizedBodyHtml,
            Long coverAssetId,
            com.eypasoft.euframe.content.api.model.ContentRating rating,
            com.eypasoft.euframe.content.api.model.ArticleVisibility visibility,
            List<String> tags,
            List<ContentArticleWriteModel.TaxonomyAssignment> taxonomy,
            ContentDownloadSettings downloads,
            PreparedStructuredRevision structured,
            PreparedPendingLiterature preparedPendingLiterature,
            List<ChapterRevision> chapterRevisions,
            List<Long> rawRemovedChapterIds,
            List<Integer> rawRemovedPositions,
            GameMetadataRevision gameMetadata,
            String gameDeveloper,
            String gameEngine,
            MusicMetadataRevision musicMetadata,
            String albumTitle,
            String albumArtist,
            GalleryLayout galleryLayout
    ) {
        List<Long> effectiveTaxonomyIds = taxonomy == null
                ? base.taxonomyTermIds()
                : taxonomy.stream().map(ContentArticleWriteModel.TaxonomyAssignment::termId).toList();
        ContentDownloadSettings effectiveDownloads = downloads != null ? downloads : base.downloads();
        CreateContentArticleCommand.TypedContentCommand updatedContent = switch (base.content()) {
            case CreateContentArticleCommand.VideoCommand video -> structured.videoCommand() != null
                    ? structured.videoCommand()
                    : video;
            case CreateContentArticleCommand.MusicCommand music -> new CreateContentArticleCommand.MusicCommand(
                    musicMetadata == null ? music.albumTitle() : albumTitle,
                    musicMetadata == null ? music.albumArtist() : albumArtist,
                    musicMetadata == null ? music.releaseDate() : musicMetadata.releaseDate(),
                    structured.musicCommand() != null ? structured.musicCommand().tracks() : music.tracks()
            );
            case CreateContentArticleCommand.GalleryCommand gallery -> new CreateContentArticleCommand.GalleryCommand(
                    galleryLayout == null ? gallery.layout() : galleryLayout,
                    structured.galleryCommand() != null ? structured.galleryCommand().images() : gallery.images()
            );
            case CreateContentArticleCommand.GameCommand game -> new CreateContentArticleCommand.GameCommand(
                    gameMetadata == null ? game.developer() : gameDeveloper,
                    gameMetadata == null ? game.engine() : gameEngine,
                    gameMetadata == null ? game.releaseDate() : gameMetadata.releaseDate(),
                    structured.gameCommand() != null ? structured.gameCommand().releases() : game.releases(),
                    structured.gameMediaCommands() != null ? structured.gameMediaCommands() : game.media()
            );
            case CreateContentArticleCommand.LiteratureCommand literature -> preparedPendingLiterature != null
                    ? preparedPendingLiterature.command()
                    : literature;
        };
        if (type != ArticleType.LITERATURE
                && ((chapterRevisions != null && !chapterRevisions.isEmpty())
                    || (rawRemovedChapterIds != null && !rawRemovedChapterIds.isEmpty())
                    || (rawRemovedPositions != null && !rawRemovedPositions.isEmpty()))) {
            throw new BusinessException("只有文学稿件支持按章修订或移除章节");
        }
        return new CreateContentArticleCommand(
                base.type(),
                null,
                visibility != null ? visibility : base.visibility(),
                title,
                summary,
                sanitizedBodyHtml,
                coverAssetId,
                rating != null ? rating : base.rating(),
                tags,
                effectiveTaxonomyIds,
                updatedContent,
                effectiveDownloads
        );
    }

    private PreparedPendingLiterature preparePendingLiteratureChapters(
            long articleId,
            ArticleType type,
            CreateContentArticleCommand.LiteratureCommand base,
            List<ChapterRevision> revisionsList,
            List<Long> rawRemovedIds,
            List<Integer> rawRemovedPositions
    ) {
        Set<Long> removedIds = normalizeRemovedChapterIds(type, rawRemovedIds);
        Set<Integer> removedPositions = new LinkedHashSet<>();
        if (rawRemovedPositions != null) {
            for (Integer pos : rawRemovedPositions) {
                if (pos == null || pos < 0 || pos >= base.chapters().size()) {
                    throw new BusinessException("待移除的修订稿章节序号无效");
                }
                if (!removedPositions.add(pos)) {
                    throw new BusinessException("待移除的修订稿章节序号重复");
                }
            }
        }
        Set<Long> baseIds = new LinkedHashSet<>();
        for (CreateContentArticleCommand.LiteratureChapterCommand ch : base.chapters()) {
            if (ch.chapterId() != null) baseIds.add(ch.chapterId());
        }
        if (!baseIds.containsAll(removedIds)) {
            throw new BusinessException("提交了不属于当前修订稿的待移除章节 ID");
        }

        Map<Long, ChapterRevision> editsById = new LinkedHashMap<>();
        Map<Integer, ChapterRevision> editsByPosition = new LinkedHashMap<>();
        if (revisionsList != null) {
            if (revisionsList.size() > LiteratureContentPreparer.MAX_CHAPTERS) {
                throw new BusinessException("单次修订章节数超出上限");
            }
            for (ChapterRevision edit : revisionsList) {
                if (edit == null) throw new BusinessException("修订章节参数无效");
                if (edit.chapterId() != null) {
                    if (edit.chapterId() <= 0 || !baseIds.contains(edit.chapterId()) || editsById.put(edit.chapterId(), edit) != null) {
                        throw new BusinessException("修订章节 ID 无效或重复");
                    }
                    if (removedIds.contains(edit.chapterId())) {
                        throw new BusinessException("同一章节不能同时修订与移除");
                    }
                } else if (edit.position() != null) {
                    int pos = edit.position();
                    if (pos < 0 || pos >= base.chapters().size() || editsByPosition.put(pos, edit) != null) {
                        throw new BusinessException("修订章节序号无效或重复");
                    }
                    if (removedPositions.contains(pos)) {
                        throw new BusinessException("同一章节不能同时修订与移除");
                    }
                } else {
                    throw new BusinessException("修订章节必须提供章节 ID 或修订稿位置序号");
                }
            }
        }

        Map<Long, String> liveBodies = loadLiveChapterBodies(articleId, editsById.keySet());
        List<CreateContentArticleCommand.LiteratureChapterCommand> merged = new ArrayList<>(base.chapters().size());
        List<Long> chapterImageIds = new ArrayList<>();
        for (int index = 0; index < base.chapters().size(); index++) {
            CreateContentArticleCommand.LiteratureChapterCommand current = base.chapters().get(index);
            if (removedPositions.contains(index) || (current.chapterId() != null && removedIds.contains(current.chapterId()))) {
                continue;
            }
            ChapterRevision edit = current.chapterId() != null
                    ? editsById.get(current.chapterId())
                    : editsByPosition.get(index);
            if (edit == null) {
                merged.add(current);
                continue;
            }
            String chapterTitle = ReviewInputRules.truncated(edit.title(), LiteratureContentPreparer.MAX_TITLE_LENGTH);
            if (chapterTitle == null) throw new BusinessException("章节标题不能为空");
            if (edit.bodyHtml() != null && edit.bodyHtml().length() > LiteratureContentPreparer.MAX_BODY_LENGTH) {
                throw new BusinessException("章节「" + chapterTitle + "」正文内容过长");
            }
            RichTextSanitizerPort.SanitizedBody sanitized = edit.bodyHtml() == null
                    ? RichTextSanitizerPort.SanitizedBody.EMPTY
                    : sanitizer.sanitizeBody(edit.bodyHtml());
            if (sanitized.plainText().isBlank() && sanitized.images().count() == 0) {
                throw new BusinessException("章节「" + chapterTitle + "」正文不能为空");
            }
            chapterImageIds.addAll(sanitized.images().siteAssetIds());
            String updatedBodyHtml = current.chapterId() != null
                    && current.bodyHtml() == null
                    && Objects.equals(sanitized.html(), liveBodies.get(current.chapterId()))
                    ? null
                    : sanitized.html();
            merged.add(new CreateContentArticleCommand.LiteratureChapterCommand(
                    current.chapterId(),
                    chapterTitle,
                    updatedBodyHtml
            ));
        }
        if (merged.isEmpty()) {
            throw new BusinessException("小说作品至少需要保留一章正文");
        }
        return new PreparedPendingLiterature(new CreateContentArticleCommand.LiteratureCommand(merged), List.copyOf(chapterImageIds));
    }

    private Map<Long, String> loadLiveChapterBodies(long articleId, Set<Long> chapterIds) {
        if (chapterReader == null || chapterIds.isEmpty()) return Map.of();
        return chapterReader.findBodyMap(articleId, chapterIds);
    }

    @Override
    @Transactional(readOnly = true)
    public ContentAdministrationView.DashboardCounts dashboardCounts() {
        return content.dashboardCounts();
    }

    @Override
    @Transactional(readOnly = true)
    public long countPendingReviews() {
        return content.countReviewQueue();
    }

    private ContentDownloadSettings normalizeDownloads(
            long articleId,
            long reviewerId,
            ContentDownloadSettings settings,
            Set<Long> validatedStructuredAssets,
            Set<Long> storedRevisionAssets
    ) {
        if (settings == null) return null;
        if (settings.resources().size() > MAX_DOWNLOAD_RESOURCES) {
            throw new BusinessException("每篇作品最多配置 " + MAX_DOWNLOAD_RESOURCES + " 个下载文件");
        }
        Set<Long> seen = new LinkedHashSet<>();
        List<ContentDownloadSettings.Resource> normalized = new ArrayList<>(settings.resources().size());
        for (ContentDownloadSettings.Resource resource : settings.resources()) {
            if (resource == null || resource.assetId() <= 0) {
                throw new BusinessException("下载文件参数无效");
            }
            long assetId = resource.assetId();
            if (!seen.add(assetId)) {
                throw new BusinessException("同一个文件只能配置一条下载规则");
            }
            if (!validatedStructuredAssets.contains(assetId)
                    && !storedRevisionAssets.contains(assetId)
                    && !content.isUsableReviewDownloadAsset(articleId, assetId, reviewerId)) {
                throw new BusinessException("下载文件必须属于当前作品、作者或审核员且已完成上传");
            }
            normalized.add(new ContentDownloadSettings.Resource(assetId, resource.policy()));
        }
        return new ContentDownloadSettings(normalized, settings.ebookPolicy());
    }

    private static GalleryLayout parseGalleryLayout(String raw, ArticleType articleType) {
        String normalized = ReviewInputRules.truncated(raw, 24);
        if (normalized == null) return null;
        if (articleType != ArticleType.GALLERY) {
            throw new BusinessException("只有图集稿件支持修订排版方式");
        }
        try {
            return GalleryLayout.valueOf(normalized.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new BusinessException("图集排版方式无效");
        }
    }

    private static Set<Long> normalizeRemovedChapterIds(ArticleType articleType, List<Long> values) {
        if (values == null || values.isEmpty()) return Set.of();
        if (articleType != ArticleType.LITERATURE) {
            throw new BusinessException("只有文学稿件支持移除章节");
        }
        if (values.size() > LiteratureContentPreparer.MAX_CHAPTERS) {
            throw new BusinessException("单次移除章节数超出上限");
        }
        Set<Long> result = new LinkedHashSet<>();
        for (Long id : values) {
            if (id == null || id <= 0 || !result.add(id)) {
                throw new BusinessException("待移除章节 ID 无效或重复");
            }
        }
        return Set.copyOf(result);
    }

    private List<ContentAdministrationPort.RevisedChapter> normalizeChapters(
            ArticleType articleType, List<ChapterRevision> values, Set<Long> removedIds) {
        if (values == null || values.isEmpty()) return List.of();
        if (articleType != ArticleType.LITERATURE) {
            throw new BusinessException("只有文学稿件支持按章修订内容");
        }
        if (values.size() > LiteratureContentPreparer.MAX_CHAPTERS) {
            throw new BusinessException("单次修订章节数超出上限");
        }
        Set<Long> chapterIds = new LinkedHashSet<>();
        List<ContentAdministrationPort.RevisedChapter> result = new ArrayList<>(values.size());
        for (ChapterRevision chapter : values) {
            if (chapter == null || chapter.chapterId() == null || chapter.chapterId() <= 0 || !chapterIds.add(chapter.chapterId())) {
                throw new BusinessException("修订章节 ID 无效或重复");
            }
            if (removedIds.contains(chapter.chapterId())) {
                throw new BusinessException("同一章节不能同时修订与移除");
            }
            String chapterTitle = ReviewInputRules.truncated(chapter.title(), LiteratureContentPreparer.MAX_TITLE_LENGTH);
            if (chapterTitle == null) {
                throw new BusinessException("章节标题不能为空");
            }
            if (chapter.bodyHtml() != null && chapter.bodyHtml().length() > LiteratureContentPreparer.MAX_BODY_LENGTH) {
                throw new BusinessException("章节「" + chapterTitle + "」正文内容过长");
            }
            RichTextSanitizerPort.SanitizedBody sanitized = chapter.bodyHtml() == null
                    ? RichTextSanitizerPort.SanitizedBody.EMPTY
                    : sanitizer.sanitizeBody(chapter.bodyHtml());
            if (sanitized.plainText().isBlank() && sanitized.images().count() == 0) {
                throw new BusinessException("章节「" + chapterTitle + "」正文不能为空");
            }
            result.add(new ContentAdministrationPort.RevisedChapter(
                    chapter.chapterId(),
                    chapterTitle,
                    sanitized.html(),
                    sanitized.plainText(),
                    LiteratureWordCount.of(sanitized.plainText()),
                    sanitized.images().siteAssetIds()
            ));
        }
        return List.copyOf(result);
    }

    private static List<String> normalizeTags(List<String> values) {
        if (values == null) return List.of();
        Set<String> normalizedKeys = new LinkedHashSet<>();
        List<String> normalized = new ArrayList<>();
        for (String value : values) {
            String tag = ReviewInputRules.truncated(value, 60);
            if (tag != null && normalizedKeys.add(tag.toLowerCase(Locale.ROOT))) normalized.add(tag);
        }
        if (normalized.size() > 30) throw new BusinessException("标签最多 30 个");
        return List.copyOf(normalized);
    }
}
