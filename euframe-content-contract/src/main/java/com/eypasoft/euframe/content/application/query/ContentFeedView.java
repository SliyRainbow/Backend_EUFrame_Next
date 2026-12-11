package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.domain.model.ArticleType;

import java.time.Instant;
import java.util.List;

/**
 * 内容信息流卡片视图契约，供频道列表与关注动态共用。
 *
 * <p>作者资料与有效封面地址已在内容模块内完成解析与装配，调用方可直接使用。</p>
 */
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
            PreviewView preview,
            String editorRecommendation
    ) {
        public Item { tags = List.copyOf(tags); }
        public Item(String id, String authorId, ArticleType type, String title, String summary,
                    CoverView cover, AuthorView author, StatisticsView stats, Instant publishedAt,
                    List<String> tags, PreviewView preview) {
            this(id, authorId, type, title, summary, cover, author, stats, publishedAt, tags, preview, null);
        }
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
    public record GamePreview(
            String kind,
            String engine,
            List<String> platforms,
            List<String> screenshots
    ) implements PreviewView {
        public GamePreview {
            platforms = platforms == null ? List.of() : List.copyOf(platforms);
            screenshots = screenshots == null ? List.of() : List.copyOf(screenshots);
        }

        public GamePreview(String kind, String engine) {
            this(kind, engine, List.of(), List.of());
        }
    }
}
