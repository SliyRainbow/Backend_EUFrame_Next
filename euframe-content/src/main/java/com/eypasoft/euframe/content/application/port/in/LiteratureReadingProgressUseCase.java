package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.application.query.LiteratureReadingProgressView;

import java.time.Instant;
import java.util.Optional;

/**
 * 登录用户的文学作品阅读进度读写用例。
 */
public interface LiteratureReadingProgressUseCase {

    /**
     * 读取当前用户在指定作品上的阅读进度；无记录或原章节已删除/不再可见时返回空。
     */
    Optional<LiteratureReadingProgressView> find(long articleId, long userId, ContentRating viewerRating);

    /**
     * 按 last-write-wins 语义写入或更新阅读进度，并将 scrollRatio 钳位到 [0, 1]。
     */
    LiteratureReadingProgressView upsert(
            long articleId,
            long userId,
            ContentRating viewerRating,
            long chapterId,
            Double scrollRatio,
            Instant clientUpdatedAt
    );
}
