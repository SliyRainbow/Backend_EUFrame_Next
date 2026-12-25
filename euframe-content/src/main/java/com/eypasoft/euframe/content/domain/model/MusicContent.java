package com.eypasoft.euframe.content.domain.model;

import com.eypasoft.euframe.content.api.model.LyricsFormat;

import com.eypasoft.euframe.content.api.model.ArticleType;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

public record MusicContent(
        String albumTitle,
        String albumArtist,
        LocalDate releaseDate,
        List<MusicTrack> tracks
) implements ArticleContent {

    public MusicContent {
        tracks = List.copyOf(Objects.requireNonNull(tracks, "tracks"));
        if (tracks.stream().map(MusicTrack::position).distinct().count() != tracks.size()) {
            throw new IllegalArgumentException("music track positions must be unique");
        }
    }

    @Override
    public ArticleType type() {
        return ArticleType.MUSIC;
    }

    public record MusicTrack(
            long id,
            String title,
            String artist,
            int discNumber,
            int trackNumber,
            int position,
            long audioAssetId,
            Long coverAssetId,
            Long durationMs,
            List<MusicLyrics> lyrics
    ) {
        public MusicTrack {
            if (id <= 0 || audioAssetId <= 0) throw new IllegalArgumentException("track and audio asset IDs must be positive");
            if (title == null || title.isBlank()) throw new IllegalArgumentException("track title must not be blank");
            title = title.trim();
            if (discNumber <= 0 || trackNumber <= 0 || position < 0) {
                throw new IllegalArgumentException("disc and track numbers must be positive and position must not be negative");
            }
            if (coverAssetId != null && coverAssetId <= 0) throw new IllegalArgumentException("cover asset ID must be positive");
            if (durationMs != null && durationMs < 0) throw new IllegalArgumentException("track duration must not be negative");
            lyrics = List.copyOf(Objects.requireNonNull(lyrics, "lyrics"));
        }
    }

    public record MusicLyrics(
            long id,
            String languageTag,
            LyricsFormat format,
            String contentText,
            Long sourceAssetId,
            int offsetMs,
            boolean defaultLyrics
    ) {
        public MusicLyrics {
            if (id <= 0) throw new IllegalArgumentException("lyrics ID must be positive");
            if (languageTag == null || languageTag.isBlank()) throw new IllegalArgumentException("lyrics language tag must not be blank");
            languageTag = languageTag.trim();
            format = Objects.requireNonNull(format, "format");
            if ((contentText == null || contentText.isBlank()) && sourceAssetId == null) {
                throw new IllegalArgumentException("lyrics require inline content or a source asset");
            }
            if (sourceAssetId != null && sourceAssetId <= 0) throw new IllegalArgumentException("lyrics asset ID must be positive");
        }
    }
}
