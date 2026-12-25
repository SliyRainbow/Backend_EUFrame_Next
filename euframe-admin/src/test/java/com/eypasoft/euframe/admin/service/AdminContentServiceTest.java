package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.content.api.ContentReviewQuery;
import com.eypasoft.euframe.content.api.ManageContentUseCase;
import com.eypasoft.euframe.content.api.model.ArticleVisibility;
import com.eypasoft.euframe.content.api.model.ContentDownloadSettings;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.model.DownloadPolicy;
import com.eypasoft.euframe.content.api.model.GameArchitecture;
import com.eypasoft.euframe.content.api.model.GamePlatform;
import com.eypasoft.euframe.content.api.model.LyricsFormat;
import com.eypasoft.euframe.content.api.model.SubtitleFormat;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AdminContentServiceTest {

    @Test
    void mapsApproveAndRejectActionsToContentContract() {
        ManageContentUseCase content = mock(ManageContentUseCase.class);
        AdminContentService service = new AdminContentService(content, mock(ContentReviewQuery.class));

        AdminDTO.ReviewRequest approve = new AdminDTO.ReviewRequest();
        approve.setAction("APPROVE");
        approve.setReason(null);
        approve.setVersion(2L);
        service.review(11L, approve, 7L);

        AdminDTO.ReviewRequest reject = new AdminDTO.ReviewRequest();
        reject.setAction("reject");
        reject.setReasonCode("COPYRIGHT");
        reject.setReason("copyright");
        reject.setVersion(3L);
        service.review(12L, reject, 7L);

        verify(content).review(11L, ManageContentUseCase.ReviewDecision.APPROVE, null, null, null, 2L, 7L);
        verify(content).review(12L, ManageContentUseCase.ReviewDecision.REJECT, "COPYRIGHT", "copyright", null, 3L, 7L);
    }

    @Test
    void mapsTakeDownAndDeletionToContentContract() {
        ManageContentUseCase content = mock(ManageContentUseCase.class);
        AdminContentService service = new AdminContentService(content, mock(ContentReviewQuery.class));
        AdminDTO.ContentActionRequest request = new AdminDTO.ContentActionRequest();
        request.setReasonCode("COPYRIGHT");
        request.setReason("未授权转载");
        request.setNote("读者举报");
        request.setVersion(5L);

        service.takeDown(11L, request, 7L);
        service.delete(12L, request, 7L);

        verify(content).takeDown(11L, "COPYRIGHT", "未授权转载", "读者举报", 5L, 7L);
        verify(content).delete(12L, "COPYRIGHT", "未授权转载", "读者举报", 5L, 7L);
    }

    @Test
    void mapsModeratorRevisionToContentContract() {
        ManageContentUseCase content = mock(ManageContentUseCase.class);
        AdminContentService service = new AdminContentService(content, mock(ContentReviewQuery.class));
        AdminDTO.ReviewRevisionRequest request = new AdminDTO.ReviewRevisionRequest();
        request.setTitle("revised title");
        request.setSummary("summary");
        request.setBodyHtml("<p>body</p>");
        request.setCoverAssetId(23L);
        request.setNote("fixed title and cover");
        request.setVersion(4L);

        service.revise(11L, request, 7L);

        verify(content).revise(11L, new ManageContentUseCase.ReviewRevision(
                "revised title", "summary", "<p>body</p>", 23L,
                List.of(), "fixed title and cover", 4L), 7L);
    }

    @Test
    void mapsChapterAndGameMetadataRevisionAndBatchChapters() {
        ManageContentUseCase content = mock(ManageContentUseCase.class);
        ContentReviewQuery review = mock(ContentReviewQuery.class);
        AdminContentService service = new AdminContentService(content, review);

        service.getReviewChapters(11L, List.of(101L, 102L));
        verify(review).chapters(11L, List.of(101L, 102L));

        AdminDTO.ReviewChapterRevisionRequest chapter = new AdminDTO.ReviewChapterRevisionRequest();
        chapter.setChapterId(101L);
        chapter.setTitle("第一章");
        chapter.setBodyHtml("<p>正文</p>");
        AdminDTO.GameMetadataRevisionRequest gameMetadata = new AdminDTO.GameMetadataRevisionRequest();
        gameMetadata.setDeveloper("溯光工作室");
        gameMetadata.setEngine("Unity");
        gameMetadata.setReleaseDate(LocalDate.of(2026, 8, 15));

        AdminDTO.ReviewRevisionRequest request = new AdminDTO.ReviewRevisionRequest();
        request.setTitle("revised title");
        request.setSummary("summary");
        request.setBodyHtml("<p>body</p>");
        request.setRating(ContentRating.TEEN);
        request.setChapters(List.of(chapter));
        request.setGameMetadata(gameMetadata);
        request.setNote("补充章节与规格");
        request.setVersion(4L);

        service.revise(11L, request, 7L);

        verify(content).revise(11L, new ManageContentUseCase.ReviewRevision(
                "revised title", "summary", "<p>body</p>", null, ContentRating.TEEN,
                List.of(),
                List.of(new ManageContentUseCase.ChapterRevision(101L, "第一章", "<p>正文</p>")),
                new ManageContentUseCase.GameMetadataRevision("溯光工作室", "Unity", LocalDate.of(2026, 8, 15)),
                "补充章节与规格", 4L), 7L);
    }

    @Test
    void mapsStructuredTypedMediaAndDownloadsToContentContract() {
        ManageContentUseCase content = mock(ManageContentUseCase.class);
        AdminContentService service = new AdminContentService(content, mock(ContentReviewQuery.class));

        AdminDTO.VideoSubtitleRevisionRequest subtitle = new AdminDTO.VideoSubtitleRevisionRequest();
        subtitle.setSubtitleId(12L);
        subtitle.setAssetId(601L);
        subtitle.setLanguageTag("zh-CN");
        subtitle.setLabel("简体中文");
        subtitle.setFormat(SubtitleFormat.ASS);
        subtitle.setDefaultSubtitle(true);
        subtitle.setPosition(0);

        AdminDTO.VideoEpisodeRevisionRequest episode = new AdminDTO.VideoEpisodeRevisionRequest();
        episode.setEpisodeId(11L);
        episode.setTitle("第一集");
        episode.setPosition(0);
        episode.setVideoAssetId(501L);
        episode.setPosterAssetId(502L);
        episode.setSubtitles(List.of(subtitle));

        AdminDTO.MusicLyricsRevisionRequest lyrics = new AdminDTO.MusicLyricsRevisionRequest();
        lyrics.setLyricsId(22L);
        lyrics.setLanguageTag("zh-CN");
        lyrics.setFormat(LyricsFormat.LRC);
        lyrics.setSourceAssetId(702L);
        lyrics.setOffsetMs(-250);
        lyrics.setDefaultLyrics(true);

        AdminDTO.MusicTrackRevisionRequest track = new AdminDTO.MusicTrackRevisionRequest();
        track.setTrackId(21L);
        track.setTitle("星尘");
        track.setArtist("群星");
        track.setDiscNumber(1);
        track.setTrackNumber(1);
        track.setPosition(0);
        track.setAudioAssetId(701L);
        track.setLyrics(List.of(lyrics));

        AdminDTO.GalleryImageRevisionRequest galleryImage = new AdminDTO.GalleryImageRevisionRequest();
        galleryImage.setImageId(31L);
        galleryImage.setImageAssetId(801L);
        galleryImage.setPosition(0);
        galleryImage.setTitle("插画一");
        galleryImage.setCaption("说明");
        galleryImage.setAltText("替代文本");

        AdminDTO.GamePackageRevisionRequest gamePkg = new AdminDTO.GamePackageRevisionRequest();
        gamePkg.setPackageId(42L);
        gamePkg.setAssetId(901L);
        gamePkg.setLabel("Win64");
        gamePkg.setPlatform(GamePlatform.WINDOWS);
        gamePkg.setArchitecture(GameArchitecture.X64);
        gamePkg.setPosition(0);

        AdminDTO.GameDownloadLinkRevisionRequest gameLink = new AdminDTO.GameDownloadLinkRevisionRequest();
        gameLink.setLinkId(43L);
        gameLink.setLabel("百度网盘");
        gameLink.setUrl("https://pan.baidu.com/s/1abc");
        gameLink.setExtractionCode("8899");
        gameLink.setPlatform(GamePlatform.WINDOWS);
        gameLink.setPosition(0);
        gameLink.setDownloadPolicy(DownloadPolicy.PASS);

        AdminDTO.GameReleaseRevisionRequest gameRelease = new AdminDTO.GameReleaseRevisionRequest();
        gameRelease.setReleaseId(41L);
        gameRelease.setVersionName("v1.2.0");
        gameRelease.setReleaseDate(LocalDate.of(2026, 12, 15));
        gameRelease.setNotes("正式版");
        gameRelease.setPosition(0);
        gameRelease.setPackages(List.of(gamePkg));
        gameRelease.setLinks(List.of(gameLink));

        AdminDTO.GameMediaRevisionRequest gameMedia = new AdminDTO.GameMediaRevisionRequest();
        gameMedia.setAssetId(905L);
        gameMedia.setPosition(0);
        gameMedia.setLabel("实机画面");

        AdminDTO.DownloadResourceRequest downloadResource = new AdminDTO.DownloadResourceRequest();
        downloadResource.setAssetId(301L);
        downloadResource.setPolicy(DownloadPolicy.REPLY);
        AdminDTO.ReviewDownloadsRequest downloads = new AdminDTO.ReviewDownloadsRequest();
        downloads.setResources(List.of(downloadResource));
        downloads.setEbookPolicy(DownloadPolicy.SIGNIN);

        AdminDTO.MusicMetadataRevisionRequest music = new AdminDTO.MusicMetadataRevisionRequest();
        music.setAlbumTitle("专辑");
        music.setAlbumArtist("群星");
        music.setReleaseDate(LocalDate.of(2026, 6, 1));

        AdminDTO.ReviewRevisionRequest request = new AdminDTO.ReviewRevisionRequest();
        request.setTitle("revised title");
        request.setSummary("summary");
        request.setBodyHtml("<p>body</p>");
        request.setVisibility(ArticleVisibility.UNLISTED);
        request.setTaxonomyTermIds(List.of(12L, 15L));
        request.setVideoEpisodes(List.of(episode));
        request.setMusicTracks(List.of(track));
        request.setGalleryImages(List.of(galleryImage));
        request.setGameReleases(List.of(gameRelease));
        request.setGameMedia(List.of(gameMedia));
        request.setMusicMetadata(music);
        request.setGalleryLayout("GRID");
        request.setDownloads(downloads);
        request.setNote("更新结构化资源与下载权限");
        request.setVersion(6L);

        service.revise(11L, request, 7L);

        verify(content).revise(11L, new ManageContentUseCase.ReviewRevision(
                "revised title", "summary", "<p>body</p>", null,
                null, ArticleVisibility.UNLISTED,
                List.of(), List.of(12L, 15L),
                List.of(), List.of(), List.of(),
                List.of(new ManageContentUseCase.VideoEpisodeRevision(
                        11L, "第一集", 0, 501L, 502L,
                        List.of(new ManageContentUseCase.VideoSubtitleRevision(
                                12L, 601L, "zh-CN", "简体中文", SubtitleFormat.ASS, true, 0)))),
                List.of(new ManageContentUseCase.MusicTrackRevision(
                        21L, "星尘", "群星", 1, 1, 0, 701L, null,
                        List.of(new ManageContentUseCase.MusicLyricsRevision(
                                22L, "zh-CN", LyricsFormat.LRC, null, 702L, -250, true)))),
                List.of(new ManageContentUseCase.GalleryImageRevision(
                        31L, 801L, 0, "插画一", "说明", "替代文本")),
                List.of(new ManageContentUseCase.GameReleaseRevision(
                        41L, "v1.2.0", LocalDate.of(2026, 12, 15), "正式版", 0,
                        List.of(new ManageContentUseCase.GamePackageRevision(
                                42L, 901L, "Win64", GamePlatform.WINDOWS, GameArchitecture.X64, 0)),
                        List.of(new ManageContentUseCase.GameDownloadLinkRevision(
                                43L, "百度网盘", "https://pan.baidu.com/s/1abc", "8899", GamePlatform.WINDOWS, 0, DownloadPolicy.PASS)))),
                List.of(new ManageContentUseCase.GameMediaRevision(905L, 0, "实机画面")),
                null,
                new ManageContentUseCase.MusicMetadataRevision("专辑", "群星", LocalDate.of(2026, 6, 1)),
                "GRID",
                new ContentDownloadSettings(
                        List.of(new ContentDownloadSettings.Resource(301L, DownloadPolicy.REPLY)),
                        DownloadPolicy.SIGNIN),
                "更新结构化资源与下载权限", 6L), 7L);
    }
}
