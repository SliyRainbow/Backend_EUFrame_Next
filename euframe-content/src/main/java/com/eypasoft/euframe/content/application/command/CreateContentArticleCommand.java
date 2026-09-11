package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.content.domain.model.*;

import java.time.LocalDate;
import java.util.List;

public record CreateContentArticleCommand(
        ArticleType type,
        ArticleStatus status,
        ArticleVisibility visibility,
        String slug,
        String title,
        String summary,
        String bodyHtml,
        Long coverAssetId,
        ContentRating rating,
        List<String> tags,
        List<Long> taxonomyTermIds,
        TypedContentCommand content
) {
    public CreateContentArticleCommand {
        tags = tags == null ? List.of() : List.copyOf(tags);
        taxonomyTermIds = taxonomyTermIds == null ? List.of() : List.copyOf(taxonomyTermIds);
    }

    public sealed interface TypedContentCommand permits VideoCommand, MusicCommand {
        ArticleType type();
    }

    public record VideoCommand(List<VideoEpisodeCommand> episodes) implements TypedContentCommand {
        public VideoCommand {
            episodes = episodes == null ? List.of() : List.copyOf(episodes);
        }

        @Override
        public ArticleType type() {
            return ArticleType.VIDEO;
        }
    }

    public record VideoEpisodeCommand(
            Long episodeId,
            String title,
            int position,
            long videoAssetId,
            Long posterAssetId,
            boolean preview,
            List<VideoSubtitleCommand> subtitles
    ) {
        public VideoEpisodeCommand {
            subtitles = subtitles == null ? List.of() : List.copyOf(subtitles);
        }

        public VideoEpisodeCommand(
                String title, int position, long videoAssetId, Long posterAssetId,
                boolean preview, List<VideoSubtitleCommand> subtitles
        ) {
            this(null, title, position, videoAssetId, posterAssetId, preview, subtitles);
        }
    }

    public record VideoSubtitleCommand(
            long assetId,
            String languageTag,
            String label,
            SubtitleFormat format,
            boolean defaultSubtitle,
            int position
    ) { }

    public record MusicCommand(
            String albumTitle,
            String albumArtist,
            LocalDate releaseDate,
            List<MusicTrackCommand> tracks
    ) implements TypedContentCommand {
        public MusicCommand {
            tracks = tracks == null ? List.of() : List.copyOf(tracks);
        }

        @Override
        public ArticleType type() {
            return ArticleType.MUSIC;
        }
    }

    public record MusicTrackCommand(
            Long trackId,
            String title,
            String artist,
            int discNumber,
            int trackNumber,
            int position,
            long audioAssetId,
            Long coverAssetId,
            List<MusicLyricsCommand> lyrics
    ) {
        public MusicTrackCommand {
            lyrics = lyrics == null ? List.of() : List.copyOf(lyrics);
        }

        public MusicTrackCommand(
                String title, String artist, int discNumber, int trackNumber, int position,
                long audioAssetId, Long coverAssetId, List<MusicLyricsCommand> lyrics
        ) {
            this(null, title, artist, discNumber, trackNumber, position, audioAssetId, coverAssetId, lyrics);
        }
    }

    public record MusicLyricsCommand(
            String languageTag,
            LyricsFormat format,
            String contentText,
            Long sourceAssetId,
            int offsetMs,
            boolean defaultLyrics
    ) { }
}
