package com.eypasoft.euframe.content.domain.model;

import com.eypasoft.euframe.content.api.model.SubtitleFormat;

import com.eypasoft.euframe.content.api.model.ArticleType;

import java.util.List;
import java.util.Objects;

public record VideoContent(List<VideoEpisode> episodes) implements ArticleContent {

    public VideoContent {
        episodes = List.copyOf(Objects.requireNonNull(episodes, "episodes"));
        ensureUniquePositions(episodes.stream().map(VideoEpisode::position).toList(), "video episode");
    }

    @Override
    public ArticleType type() {
        return ArticleType.VIDEO;
    }

    public record VideoEpisode(
            long id,
            String title,
            int position,
            long videoAssetId,
            Long posterAssetId,
            Long durationMs,
            List<VideoSubtitle> subtitles
    ) {
        public VideoEpisode {
            if (id <= 0 || videoAssetId <= 0) throw new IllegalArgumentException("episode and video asset IDs must be positive");
            title = requireText(title, "episode title");
            if (position < 0) throw new IllegalArgumentException("episode position must not be negative");
            if (posterAssetId != null && posterAssetId <= 0) throw new IllegalArgumentException("poster asset ID must be positive");
            if (durationMs != null && durationMs < 0) throw new IllegalArgumentException("episode duration must not be negative");
            subtitles = List.copyOf(Objects.requireNonNull(subtitles, "subtitles"));
            ensureUniquePositions(subtitles.stream().map(VideoSubtitle::position).toList(), "video subtitle");
        }
    }

    public record VideoSubtitle(
            long id,
            long assetId,
            String languageTag,
            String label,
            SubtitleFormat format,
            boolean defaultSubtitle,
            int position
    ) {
        public VideoSubtitle {
            if (id <= 0 || assetId <= 0) throw new IllegalArgumentException("subtitle and asset IDs must be positive");
            languageTag = requireText(languageTag, "subtitle language tag");
            format = Objects.requireNonNull(format, "format");
            if (position < 0) throw new IllegalArgumentException("subtitle position must not be negative");
        }
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " must not be blank");
        return value.trim();
    }

    private static void ensureUniquePositions(List<Integer> positions, String field) {
        if (positions.stream().distinct().count() != positions.size()) {
            throw new IllegalArgumentException(field + " positions must be unique");
        }
    }
}
