package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.domain.model.ArticleType;

import java.time.Instant;
import java.util.List;

public final class ContentFeedView {
    private ContentFeedView() { }

    public record Page(List<Item> items, String nextCursor, boolean hasMore, int size) {
        public Page { items = List.copyOf(items); }
    }

    public record Item(
            String id,
            String authorId,
            ArticleType type,
            String title,
            String summary,
            CoverView cover,
            AuthorView author,
            StatisticsView stats,
            Instant publishedAt,
            List<String> tags,
            PreviewView preview
    ) {
        public Item { tags = List.copyOf(tags); }
    }

    public record CoverView(String id, String url, Integer width, Integer height) { }
    public record AuthorView(String id, String displayName, String avatarUrl) { }
    public record StatisticsView(long views, long likes, long comments, long favorites) { }

    public sealed interface PreviewView permits VideoPreview, MusicPreview, LiteraturePreview, GalleryPreview, GamePreview {
        String kind();
    }
    public record VideoPreview(String kind, Long durationMs) implements PreviewView { }
    public record MusicPreview(String kind, String artist, String album, Long durationMs) implements PreviewView { }
    public record LiteraturePreview(String kind, int wordCount, int readingMinutes) implements PreviewView { }
    public record GalleryPreview(String kind, String layoutStyle, String aspectRatio) implements PreviewView { }
    public record GamePreview(String kind, String engine) implements PreviewView { }
}
