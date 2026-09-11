package com.eypasoft.euframe.content.domain.model;

public record LiteratureContent(int wordCount, int readingMinutes) implements ArticleContent {
    public LiteratureContent {
        if (wordCount < 0 || readingMinutes < 0) throw new IllegalArgumentException("literature counts must not be negative");
    }

    @Override
    public ArticleType type() {
        return ArticleType.LITERATURE;
    }
}
