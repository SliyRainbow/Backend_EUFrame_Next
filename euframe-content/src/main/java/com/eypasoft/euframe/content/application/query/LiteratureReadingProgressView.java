package com.eypasoft.euframe.content.application.query;

import java.time.Instant;

/**
 * 文学作品阅读进度视图。id 一律转成字符串给前端（bigint 在 JS 里不安全）。
 */
public record LiteratureReadingProgressView(
        String articleId,
        String chapterId,
        double scrollRatio,
        Instant updatedAt
) { }
