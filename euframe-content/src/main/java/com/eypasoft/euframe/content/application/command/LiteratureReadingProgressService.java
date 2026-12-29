package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.exception.FailureReason;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.application.port.in.LiteratureReadingProgressUseCase;
import com.eypasoft.euframe.content.application.port.out.LiteratureChapterReader;
import com.eypasoft.euframe.content.application.port.out.LiteratureReadingProgressStore;
import com.eypasoft.euframe.content.application.query.ContentAccessPolicy;
import com.eypasoft.euframe.content.application.query.LiteratureReadingProgressView;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/**
 * 文学作品阅读进度读写服务：复用作品可见性与分级门禁，钳位滚动比例，并按更新时间执行 last-write-wins 合并。
 */
@Service
public class LiteratureReadingProgressService implements LiteratureReadingProgressUseCase {

    private final LiteratureReadingProgressStore store;
    private final LiteratureChapterReader chapters;
    private final ContentAccessPolicy access;
    private final Clock clock;

    @Autowired
    public LiteratureReadingProgressService(
            LiteratureReadingProgressStore store,
            LiteratureChapterReader chapters,
            ContentAccessPolicy access
    ) {
        this(store, chapters, access, Clock.systemUTC());
    }

    LiteratureReadingProgressService(
            LiteratureReadingProgressStore store,
            LiteratureChapterReader chapters,
            ContentAccessPolicy access,
            Clock clock
    ) {
        this.store = store;
        this.chapters = chapters;
        this.access = access;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<LiteratureReadingProgressView> find(long articleId, long userId, ContentRating viewerRating) {
        if (articleId <= 0 || userId <= 0) return Optional.empty();
        if (!access.canRead(articleId, userId)) return Optional.empty();

        return store.find(userId, articleId)
                .filter(saved -> chapters.findReadable(articleId, saved.chapterId())
                        .filter(row -> readableBy(row, userId, viewerRating))
                        .isPresent())
                .map(LiteratureReadingProgressService::toView);
    }

    @Override
    @Transactional
    public LiteratureReadingProgressView upsert(
            long articleId,
            long userId,
            ContentRating viewerRating,
            long chapterId,
            Double scrollRatio,
            Instant clientUpdatedAt
    ) {
        if (articleId <= 0 || chapterId <= 0) {
            throw new BusinessException(404, "章节不存在或不可访问");
        }
        access.requireReadable(articleId, userId);

        LiteratureChapterReader.ReadableChapterRow chapter = chapters.findReadable(articleId, chapterId)
                .orElseThrow(() -> new BusinessException(404, "章节不存在或不可访问"));
        if (!readableBy(chapter, userId, viewerRating)) {
            throw new BusinessException(FailureReason.RATING_RESTRICTED, "该内容受内容分级限制");
        }

        double clampedRatio = clampScrollRatio(scrollRatio);
        Instant effectiveUpdatedAt = (clientUpdatedAt != null ? clientUpdatedAt : clock.instant())
                .truncatedTo(ChronoUnit.MICROS);

        LiteratureReadingProgressStore.StoredProgress saved = store.upsertLastWriteWins(
                userId, articleId, chapterId, clampedRatio, effectiveUpdatedAt);
        return toView(saved);
    }

    static double clampScrollRatio(Double raw) {
        if (raw == null || raw.isNaN() || raw.isInfinite() || raw <= 0.0) return 0.0;
        if (raw >= 1.0) return 1.0;
        return raw;
    }

    private static boolean readableBy(LiteratureChapterReader.ReadableChapterRow row, long viewerId, ContentRating viewerRating) {
        if (viewerId == row.authorId()) return true;
        return (viewerRating == null ? ContentRating.GENERAL : viewerRating).allows(row.rating());
    }

    private static LiteratureReadingProgressView toView(LiteratureReadingProgressStore.StoredProgress row) {
        return new LiteratureReadingProgressView(
                Long.toString(row.articleId()),
                Long.toString(row.chapterId()),
                clampScrollRatio(row.scrollRatio()),
                row.updatedAt()
        );
    }
}
