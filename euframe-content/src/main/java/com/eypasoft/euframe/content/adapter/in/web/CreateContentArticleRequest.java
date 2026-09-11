package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.command.CreateContentArticleCommand;
import com.eypasoft.euframe.content.domain.model.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.Data;

import java.time.LocalDate;
import java.util.List;

@Data
public class CreateContentArticleRequest {

    @NotNull
    private ArticleType type;
    private ArticleStatus status;
    private ArticleVisibility visibility;

    @Size(max = 200)
    private String slug;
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
    private VideoPayload video;
    @Valid
    private MusicPayload music;

    public CreateContentArticleCommand toCommand() {
        CreateContentArticleCommand.TypedContentCommand content = switch (type) {
            case VIDEO -> {
                if (video == null || music != null) throw new BusinessException("VIDEO 文章必须且只能提交 video 内容");
                yield video.toCommand();
            }
            case MUSIC -> {
                if (music == null || video != null) throw new BusinessException("MUSIC 文章必须且只能提交 music 内容");
                yield music.toCommand();
            }
            default -> throw new BusinessException("当前发布接口暂只开放 VIDEO 和 MUSIC");
        };
        return new CreateContentArticleCommand(
                type, status, visibility, slug, title, summary, bodyHtml, coverAssetId, rating, tags,
                taxonomyTermIds, content
        );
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
        private boolean preview;
        @Valid
        @Size(max = 50)
        private List<VideoSubtitlePayload> subtitles;

        CreateContentArticleCommand.VideoEpisodeCommand toCommand() {
            return new CreateContentArticleCommand.VideoEpisodeCommand(
                    episodeId, title, position, videoAssetId, posterAssetId, preview,
                    subtitles == null ? List.of() : subtitles.stream().map(VideoSubtitlePayload::toCommand).toList()
            );
        }
    }

    @Data
    public static class VideoSubtitlePayload {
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
        @Max(1_000_000)
        private int position;

        CreateContentArticleCommand.VideoSubtitleCommand toCommand() {
            return new CreateContentArticleCommand.VideoSubtitleCommand(
                    assetId, languageTag, label, format, defaultSubtitle, position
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
                    languageTag, format, contentText, sourceAssetId, offsetMs, defaultLyrics
            );
        }
    }
}
