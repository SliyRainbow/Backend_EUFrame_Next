package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.api.ContentReviewQuery;
import com.eypasoft.euframe.content.api.ManageContentUseCase;
import com.eypasoft.euframe.content.api.query.ContentAdministrationView;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentDownloadSettings;
import com.eypasoft.euframe.content.api.model.MediaKind;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

@Service
public class AdminContentService {
    private final ManageContentUseCase content;
    private final ContentReviewQuery review;

    public AdminContentService(ManageContentUseCase content, ContentReviewQuery review) {
        this.content = content;
        this.review = review;
    }

    public PageResult<ContentAdministrationView.Item> getContentList(ArticleStatus status, String keyword, int page, int size) {
        return content.list(status, keyword, page, size);
    }

    public PageResult<ContentAdministrationView.Item> getContentList(
            ArticleType type, ArticleStatus status, String keyword, int page, int size
    ) {
        return content.list(type, status, keyword, page, size);
    }

    public PageResult<ContentAdministrationView.QueueItem> getReviewQueue(int page, int size) {
        return review.queue(page, size);
    }

    public PageResult<ContentAdministrationView.QueueItem> getReviewQueue(
            ArticleType type,
            ContentAdministrationView.ReviewSubject subject,
            int page,
            int size
    ) {
        return type == null && subject == null
                ? review.queue(page, size)
                : review.queue(type, subject, page, size);
    }

    public Optional<ContentAdministrationView.ReviewDetail> getReviewDetail(long articleId) {
        return review.detail(articleId);
    }

    public Optional<ContentAdministrationView.ReviewChapter> getReviewChapter(long articleId, long chapterId) {
        return review.chapter(articleId, chapterId);
    }

    public List<ContentAdministrationView.ReviewChapter> getReviewChapters(long articleId, List<Long> chapterIds) {
        return review.chapters(articleId, chapterIds);
    }

    public Optional<ContentAdministrationView.ReviewMediaLibraryPage> getReviewMediaLibrary(
            long articleId,
            long reviewerId,
            ContentAdministrationView.ReviewMediaScope scope,
            List<MediaKind> kinds,
            String keyword,
            String cursor,
            int size
    ) {
        return review.mediaLibrary(articleId, reviewerId, scope, kinds, keyword, cursor, size);
    }

    public void review(long articleId, AdminDTO.ReviewRequest request, long reviewerId) {
        ManageContentUseCase.ReviewDecision decision = "approve".equalsIgnoreCase(request.getAction())
                ? ManageContentUseCase.ReviewDecision.APPROVE
                : ManageContentUseCase.ReviewDecision.REJECT;
        content.review(articleId, decision, request.getReasonCode(), request.getReason(),
                request.getNote(), request.getVersion(), reviewerId);
    }

    public void takeDown(long articleId, AdminDTO.ContentActionRequest request, long reviewerId) {
        content.takeDown(articleId, request.getReasonCode(), request.getReason(), request.getNote(),
                request.getVersion(), reviewerId);
    }

    public void delete(long articleId, AdminDTO.ContentActionRequest request, long reviewerId) {
        content.delete(articleId, request.getReasonCode(), request.getReason(), request.getNote(),
                request.getVersion(), reviewerId);
    }

    public long revise(long articleId, AdminDTO.ReviewRevisionRequest request, long reviewerId) {
        List<ManageContentUseCase.ChapterRevision> chapters = request.getChapters() == null
                ? List.of()
                : request.getChapters().stream()
                        .map(item -> new ManageContentUseCase.ChapterRevision(
                                item.getChapterId(), item.getPosition(), item.getTitle(), item.getBodyHtml()))
                        .toList();
        List<ManageContentUseCase.VideoEpisodeRevision> videoEpisodes = request.getVideoEpisodes() == null
                ? null
                : request.getVideoEpisodes().stream()
                        .map(ep -> new ManageContentUseCase.VideoEpisodeRevision(
                                ep.getEpisodeId(),
                                ep.getTitle(),
                                ep.getPosition(),
                                ep.getVideoAssetId(),
                                ep.getPosterAssetId(),
                                ep.getSubtitles() == null ? List.of() : ep.getSubtitles().stream()
                                        .map(sub -> new ManageContentUseCase.VideoSubtitleRevision(
                                                sub.getSubtitleId(),
                                                sub.getAssetId(),
                                                sub.getLanguageTag(),
                                                sub.getLabel(),
                                                sub.getFormat(),
                                                sub.isDefaultSubtitle(),
                                                sub.getPosition()))
                                        .toList()))
                        .toList();
        List<ManageContentUseCase.MusicTrackRevision> musicTracks = request.getMusicTracks() == null
                ? null
                : request.getMusicTracks().stream()
                        .map(track -> new ManageContentUseCase.MusicTrackRevision(
                                track.getTrackId(),
                                track.getTitle(),
                                track.getArtist(),
                                track.getDiscNumber(),
                                track.getTrackNumber(),
                                track.getPosition(),
                                track.getAudioAssetId(),
                                track.getCoverAssetId(),
                                track.getLyrics() == null ? List.of() : track.getLyrics().stream()
                                        .map(lyr -> new ManageContentUseCase.MusicLyricsRevision(
                                                lyr.getLyricsId(),
                                                lyr.getLanguageTag(),
                                                lyr.getFormat(),
                                                lyr.getContentText(),
                                                lyr.getSourceAssetId(),
                                                lyr.getOffsetMs(),
                                                lyr.isDefaultLyrics()))
                                        .toList()))
                        .toList();
        List<ManageContentUseCase.GalleryImageRevision> galleryImages = request.getGalleryImages() == null
                ? null
                : request.getGalleryImages().stream()
                        .map(img -> new ManageContentUseCase.GalleryImageRevision(
                                img.getImageId(),
                                img.getImageAssetId(),
                                img.getPosition(),
                                img.getTitle(),
                                img.getCaption(),
                                img.getAltText()))
                        .toList();
        List<ManageContentUseCase.GameReleaseRevision> gameReleases = request.getGameReleases() == null
                ? null
                : request.getGameReleases().stream()
                        .map(rel -> new ManageContentUseCase.GameReleaseRevision(
                                rel.getReleaseId(),
                                rel.getVersionName(),
                                rel.getReleaseDate(),
                                rel.getNotes(),
                                rel.getPosition(),
                                rel.getPackages() == null ? List.of() : rel.getPackages().stream()
                                        .map(pkg -> new ManageContentUseCase.GamePackageRevision(
                                                pkg.getPackageId(),
                                                pkg.getAssetId(),
                                                pkg.getLabel(),
                                                pkg.getPlatform(),
                                                pkg.getArchitecture(),
                                                pkg.getPosition()))
                                        .toList(),
                                rel.getLinks() == null ? List.of() : rel.getLinks().stream()
                                        .map(link -> new ManageContentUseCase.GameDownloadLinkRevision(
                                                link.getLinkId(),
                                                link.getLabel(),
                                                link.getUrl(),
                                                link.getExtractionCode(),
                                                link.getPlatform(),
                                                link.getPosition(),
                                                link.getDownloadPolicy()))
                                        .toList()))
                        .toList();
        List<ManageContentUseCase.GameMediaRevision> gameMedia = request.getGameMedia() == null
                ? null
                : request.getGameMedia().stream()
                        .map(item -> new ManageContentUseCase.GameMediaRevision(
                                item.getAssetId(),
                                item.getPosition(),
                                item.getLabel()))
                        .toList();
        ManageContentUseCase.GameMetadataRevision gameMetadata = request.getGameMetadata() == null
                ? null
                : new ManageContentUseCase.GameMetadataRevision(
                        request.getGameMetadata().getDeveloper(),
                        request.getGameMetadata().getEngine(),
                        request.getGameMetadata().getReleaseDate());
        ManageContentUseCase.MusicMetadataRevision musicMetadata = request.getMusicMetadata() == null
                ? null
                : new ManageContentUseCase.MusicMetadataRevision(
                        request.getMusicMetadata().getAlbumTitle(),
                        request.getMusicMetadata().getAlbumArtist(),
                        request.getMusicMetadata().getReleaseDate());
        ContentDownloadSettings downloads = request.getDownloads() == null
                ? null
                : new ContentDownloadSettings(
                        request.getDownloads().getResources() == null
                                ? List.of()
                                : request.getDownloads().getResources().stream()
                                        .map(item -> new ContentDownloadSettings.Resource(
                                                item.getAssetId(), item.getPolicy()))
                                        .toList(),
                        request.getDownloads().getEbookPolicy());
        return content.revise(articleId, new ManageContentUseCase.ReviewRevision(
                request.getTitle(),
                request.getSummary(),
                request.getBodyHtml(),
                request.getCoverAssetId(),
                request.getRating(),
                request.getVisibility(),
                request.getTags(),
                request.getTaxonomyTermIds(),
                chapters,
                request.getRemovedChapterIds(),
                request.getRemovedChapterPositions(),
                videoEpisodes,
                musicTracks,
                galleryImages,
                gameReleases,
                gameMedia,
                gameMetadata,
                musicMetadata,
                request.getGalleryLayout(),
                downloads,
                request.getNote(),
                request.getVersion()
        ), reviewerId);
    }
}
