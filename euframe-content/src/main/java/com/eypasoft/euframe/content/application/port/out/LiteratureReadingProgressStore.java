package com.eypasoft.euframe.content.application.port.out;

import java.time.Instant;
import java.util.Optional;

/**
 * 文学作品阅读进度持久化端口。
 */
public interface LiteratureReadingProgressStore {

    Optional<StoredProgress> find(long userId, long articleId);

    /**
     * 按 updatedAt 执行 last-write-wins 写入：仅当现有记录不存在或 updatedAt <= 新时间戳时覆盖，并返回最终生效的记录。
     */
    StoredProgress upsertLastWriteWins(long userId, long articleId, long chapterId, double scrollRatio, Instant updatedAt);

    record StoredProgress(long userId, long articleId, long chapterId, double scrollRatio, Instant updatedAt) { }
}
