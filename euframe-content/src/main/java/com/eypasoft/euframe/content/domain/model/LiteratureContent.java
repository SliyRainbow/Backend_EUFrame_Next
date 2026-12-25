package com.eypasoft.euframe.content.domain.model;

import com.eypasoft.euframe.content.api.model.ArticleType;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * 小说：字数与阅读时长是全部章节的汇总（与章节同一事务维护），{@code chapters} 是目录——
 * 按顺序排列，不带正文（正文按章单独读取，不进作品详情缓存）。章节是作品的一部分，作品发布着读者就能看到全部章节。
 */
public record LiteratureContent(int wordCount, int readingMinutes, List<Chapter> chapters) implements ArticleContent {
    public LiteratureContent {
        if (wordCount < 0 || readingMinutes < 0) throw new IllegalArgumentException("literature counts must not be negative");
        chapters = List.copyOf(Objects.requireNonNull(chapters, "chapters"));
    }

    @Override
    public ArticleType type() {
        return ArticleType.LITERATURE;
    }

    /** @param publishedAt 这一章首次对读者可见的时间；作品还没发布过时为 null */
    public record Chapter(long id, int position, String title, int wordCount, Instant publishedAt) {
        public Chapter {
            if (id <= 0) throw new IllegalArgumentException("chapter ID must be positive");
            if (position < 0 || wordCount < 0) throw new IllegalArgumentException("chapter position and word count must not be negative");
            Objects.requireNonNull(title, "title");
        }
    }
}
