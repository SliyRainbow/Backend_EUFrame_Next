package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.content.domain.model.ContentDownloadSettings;
import com.eypasoft.euframe.content.domain.model.DownloadPolicy;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.command.CreateContentArticleCommand;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.GalleryLayout;
import com.eypasoft.euframe.content.domain.model.GameArchitecture;
import com.eypasoft.euframe.content.domain.model.GamePlatform;
import com.eypasoft.euframe.content.domain.model.LyricsFormat;
import com.eypasoft.euframe.content.domain.model.SubtitleFormat;

@Data
public class CreateContentArticleRequest {

    @NotNull
    private ArticleType type;
    private ArticleStatus status;
    private ArticleVisibility visibility;

    @NotBlank
    @Size(max = 200)
    private String title;
    @Size(max = 500)
    private String summary;
    @Size(max = 500_000)
    private String bodyHtml;
    @Positive
    private Long coverAssetId;
    private ContentRating rating;
    @Size(max = 30)
    private List<@Size(max = 60) String> tags;
    @Size(max = 64)
    private List<@Positive Long> taxonomyTermIds;

    @Valid
    private DownloadSettingsPayload downloads;

    @Data
    public static class DownloadSettingsPayload {
        @Valid @Size(max = 1000)
        private List<@NotNull DownloadResourcePayload> resources;
        private DownloadPolicy ebookPolicy;

        ContentDownloadSettings toCommand() {
            return new ContentDownloadSettings(
                    resources == null ? List.of() : resources.stream().map(resource ->
                            new ContentDownloadSettings.Resource(
                                    resource.assetId, resource.policy)).toList(), ebookPolicy);
        }
    }

    @Data
    public static class DownloadResourcePayload {
        @Positive private long assetId;
        @NotNull private DownloadPolicy policy;
    }

    @Valid
    private VideoPayload video;
    @Valid
    private MusicPayload music;
    @Valid
    private GalleryPayload gallery;
    @Valid
    private GamePayload game;
    @Valid
    private LiteraturePayload literature;

    public CreateContentArticleCommand toCommand() {
        CreateContentArticleCommand.TypedContentCommand content = switch (type) {
            case VIDEO -> onlyPayload(video, "video").toCommand();
            case MUSIC -> onlyPayload(music, "music").toCommand();
            case GALLERY -> onlyPayload(gallery, "gallery").toCommand();
            case GAME -> onlyPayload(game, "game").toCommand();
            case LITERATURE -> onlyPayload(literature, "literature").toCommand();
        };
        return new CreateContentArticleCommand(
                type, status, visibility, title, summary, bodyHtml, coverAssetId, rating, tags,
                taxonomyTermIds, content, downloads == null ? null : downloads.toCommand()
        );
    }

    /** 与类型对应的内容必须提交，且不能夹带其他品类的内容。 */
    private <P> P onlyPayload(P payload, String field) {
        long provided = Stream.of(video, music, gallery, game, literature).filter(Objects::nonNull).count();
        if (payload == null || provided != 1) throw new BusinessException(type + " 文章必须且只能提交 " + field + " 内容");
        return payload;
    }

    /** 小说的章节，按目录顺序；章节数与单章长度的上限由内容校验器给出可读的报错 */
    @Data
    public static class LiteraturePayload {
        @Valid
        private List<LiteratureChapterPayload> chapters;

        CreateContentArticleCommand.LiteratureCommand toCommand() {
            return new CreateContentArticleCommand.LiteratureCommand(
                    chapters == null ? List.of() : chapters.stream().map(LiteratureChapterPayload::toCommand).toList()
            );
        }
    }

    /** @see CreateContentArticleCommand.LiteratureChapterCommand bodyHtml 为空表示沿用这一章现在的正文 */
    @Data
    public static class LiteratureChapterPayload {
        @Positive
        private Long chapterId;
        @NotBlank
        @Size(max = 200)
        private String title;
        private String bodyHtml;

        CreateContentArticleCommand.LiteratureChapterCommand toCommand() {
            return new CreateContentArticleCommand.LiteratureChapterCommand(chapterId, title, bodyHtml);
        }
    }

    @Data
    public static class VideoPayload {
        @Valid
        @Size(max = 100)
        private List<VideoEpisodePayload> episodes;

        CreateContentArticleCommand.VideoCommand toCommand() {
            return new CreateContentArticleCommand.VideoCommand(
                    episodes == null ? List.of() : episodes.stream().map(VideoEpisodePayload::toCommand).toList()
            );
        }
    }

    @Data
    public static class VideoEpisodePayload {
        @Positive
        private Long episodeId;
        @NotBlank
        @Size(max = 200)
        private String title;
        @PositiveOrZero
        @Max(1_000_000)
        private int position;
        @Positive
        private long videoAssetId;
        @Positive
        private Long posterAssetId;
        @Valid
        @Size(max = 50)
        private List<VideoSubtitlePayload> subtitles;

        CreateContentArticleCommand.VideoEpisodeCommand toCommand() {
            return new CreateContentArticleCommand.VideoEpisodeCommand(
                    episodeId, title, position, videoAssetId, posterAssetId,
                    subtitles == null ? List.of() : subtitles.stream().map(VideoSubtitlePayload::toCommand).toList()
            );
        }
    }

    @Data
    public static class VideoSubtitlePayload {
        @Positive
        private Long subtitleId;
        @Positive
        private long assetId;
        @NotBlank
        @Size(max = 35)
        private String languageTag;
        @Size(max = 100)
        private String label;
        @NotNull
        private SubtitleFormat format;
        private boolean defaultSubtitle;
        @PositiveOrZero
        @Max(32767)
        private int position;

        CreateContentArticleCommand.VideoSubtitleCommand toCommand() {
            return new CreateContentArticleCommand.VideoSubtitleCommand(
                    subtitleId, assetId, languageTag, label, format, defaultSubtitle, position
            );
        }
    }

    @Data
    public static class MusicPayload {
        @Size(max = 200)
        private String albumTitle;
        @Size(max = 200)
        private String albumArtist;
        private LocalDate releaseDate;
        @Valid
        @Size(max = 200)
        private List<MusicTrackPayload> tracks;

        CreateContentArticleCommand.MusicCommand toCommand() {
            return new CreateContentArticleCommand.MusicCommand(
                    albumTitle, albumArtist, releaseDate,
                    tracks == null ? List.of() : tracks.stream().map(MusicTrackPayload::toCommand).toList()
            );
        }
    }

    @Data
    public static class MusicTrackPayload {
        @Positive
        private Long trackId;
        @NotBlank
        @Size(max = 200)
        private String title;
        @Size(max = 200)
        private String artist;
        @Positive
        @Max(1000)
        private int discNumber = 1;
        @Positive
        @Max(1000)
        private int trackNumber;
        @PositiveOrZero
        @Max(1_000_000)
        private int position;
        @Positive
        private long audioAssetId;
        @Positive
        private Long coverAssetId;
        @Valid
        @Size(max = 20)
        private List<MusicLyricsPayload> lyrics;

        CreateContentArticleCommand.MusicTrackCommand toCommand() {
            return new CreateContentArticleCommand.MusicTrackCommand(
                    trackId, title, artist, discNumber, trackNumber, position, audioAssetId, coverAssetId,
                    lyrics == null ? List.of() : lyrics.stream().map(MusicLyricsPayload::toCommand).toList()
            );
        }
    }

    @Data
    public static class MusicLyricsPayload {
        @Positive
        private Long lyricsId;
        @NotBlank
        @Size(max = 35)
        private String languageTag;
        @NotNull
        private LyricsFormat format;
        @Size(max = 200_000)
        private String contentText;
        @Positive
        private Long sourceAssetId;
        private int offsetMs;
        private boolean defaultLyrics;

        CreateContentArticleCommand.MusicLyricsCommand toCommand() {
            return new CreateContentArticleCommand.MusicLyricsCommand(
                    lyricsId, languageTag, format, contentText, sourceAssetId, offsetMs, defaultLyrics
            );
        }
    }

    @Data
    public static class GalleryPayload {
        private GalleryLayout layout;
        @Valid
        @Size(max = 200)
        private List<GalleryImagePayload> images;

        CreateContentArticleCommand.GalleryCommand toCommand() {
            return new CreateContentArticleCommand.GalleryCommand(
                    layout, images == null ? List.of() : images.stream().map(GalleryImagePayload::toCommand).toList()
            );
        }
    }

    @Data
    public static class GalleryImagePayload {
        @Positive
        private Long imageId;
        @Positive
        private long imageAssetId;
        @PositiveOrZero
        @Max(1_000_000)
        private int position;
        @Size(max = 200)
        private String title;
        @Size(max = 1000)
        private String caption;
        @Size(max = 300)
        private String altText;

        CreateContentArticleCommand.GalleryImageCommand toCommand() {
            return new CreateContentArticleCommand.GalleryImageCommand(
                    imageId, imageAssetId, position, title, caption, altText
            );
        }
    }

    @Data
    public static class GamePayload {
        @Size(max = 200)
        private String developer;
        @Size(max = 100)
        private String engine;
        private LocalDate releaseDate;
        @Valid
        @Size(max = 20)
        private List<GameReleasePayload> releases;
        @Valid
        @Size(max = 20)
        private List<GameMediaPayload> media;

        CreateContentArticleCommand.GameCommand toCommand() {
            return new CreateContentArticleCommand.GameCommand(
                    developer, engine, releaseDate,
                    releases == null ? List.of() : releases.stream().map(GameReleasePayload::toCommand).toList(),
                    media == null ? null : media.stream().map(GameMediaPayload::toCommand).toList()
            );
        }
    }

    @Data
    public static class GameMediaPayload {
        @Positive
        private long assetId;
        @PositiveOrZero
        @Max(1_000_000)
        private int position;
        @Size(max = 100)
        private String label;

        CreateContentArticleCommand.GameMediaCommand toCommand() {
            return new CreateContentArticleCommand.GameMediaCommand(assetId, position, label);
        }
    }

    @Data
    public static class GameReleasePayload {
        @Positive
        private Long releaseId;
        @Size(max = 64)
        private String versionName;
        private LocalDate releaseDate;
        @Size(max = 2000)
        private String notes;
        @PositiveOrZero
        @Max(1_000_000)
        private int position;
        @Valid
        @Size(max = 20)
        private List<GamePackagePayload> packages;
        @Valid
        @Size(max = 10)
        private List<GameDownloadLinkPayload> links;

        CreateContentArticleCommand.GameReleaseCommand toCommand() {
            return new CreateContentArticleCommand.GameReleaseCommand(
                    releaseId, versionName, releaseDate, notes, position,
                    packages == null ? List.of() : packages.stream().map(GamePackagePayload::toCommand).toList(),
                    links == null ? List.of() : links.stream().map(GameDownloadLinkPayload::toCommand).toList()
            );
        }
    }

    @Data
    public static class GamePackagePayload {
        @Positive
        private Long packageId;
        @Positive
        private long assetId;
        @Size(max = 100)
        private String label;
        private GamePlatform platform;
        private GameArchitecture architecture;
        @PositiveOrZero
        @Max(1_000_000)
        private int position;

        CreateContentArticleCommand.GamePackageCommand toCommand() {
            return new CreateContentArticleCommand.GamePackageCommand(packageId, assetId, label, platform, architecture, position);
        }
    }

    @Data
    public static class GameDownloadLinkPayload {
        @Positive
        private Long linkId;
        @NotBlank
        @Size(max = 100)
        private String label;
        private DownloadPolicy downloadPolicy;
        @NotBlank
        @Size(max = 2048)
        private String url;
        @Size(max = 32)
        private String extractionCode;
        private GamePlatform platform;
        @PositiveOrZero
        @Max(1_000_000)
        private int position;

        CreateContentArticleCommand.GameDownloadLinkCommand toCommand() {
            return new CreateContentArticleCommand.GameDownloadLinkCommand(linkId, label, url, extractionCode, platform, position, downloadPolicy);
        }
    }
}
