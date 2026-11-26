package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.application.port.in.ReadLiteratureChapterUseCase;
import com.eypasoft.euframe.content.application.port.out.LiteratureChapterReader;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * 按章读正文。正文不进缓存：详情缓存只放目录，章节正文可能很长（老站单章最长 70 万字符）。
 */
@Service
public class LiteratureChapterQueryService implements ReadLiteratureChapterUseCase {

    private final LiteratureChapterReader chapters;
    private final ContentBodyAccessService bodyAccess;
    private final ContentAccessPolicy access;

    public LiteratureChapterQueryService(LiteratureChapterReader chapters, ContentBodyAccessService bodyAccess, ContentAccessPolicy access) {
        this.chapters = chapters;
        this.bodyAccess = bodyAccess;
        this.access = access;
    }

    @Override
    @Transactional(readOnly = true)
    public ChapterReading read(long articleId, long chapterId, Long viewerId, ContentRating viewerRating) {
        if (articleId <= 0 || chapterId <= 0) return new NotFound();
        access.requireReadable(articleId, viewerId);
        return chapters.findReadable(articleId, chapterId)
                .<ChapterReading>map(row -> readableBy(row, viewerId, viewerRating)
                        ? new Readable(visibleChapter(articleId, viewerId, row)) : new RatingRestricted())
                .orElseGet(NotFound::new);
    }

    private LiteratureChapterView.ReadableChapter visibleChapter(long articleId, Long viewerId,
                                                                  LiteratureChapterReader.ReadableChapterRow row) {
        var chapter = row.chapter();
        return new LiteratureChapterView.ReadableChapter(chapter.id(), chapter.articleId(), chapter.position(),
                chapter.title(), bodyAccess.readable(articleId, row.authorId(), viewerId, chapter.bodyHtml()),
                chapter.wordCount(), chapter.publishedAt(), chapter.updatedAt(), chapter.previousChapterId(), chapter.nextChapterId());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<LiteratureChapterView.ChapterBody> editable(long articleId, long chapterId, long actorId) {
        if (articleId <= 0 || chapterId <= 0 || actorId <= 0) return Optional.empty();
        return chapters.findBody(articleId, chapterId)
                .filter(row -> row.authorId() == actorId)
                .map(LiteratureChapterReader.ChapterBodyRow::chapter);
    }

    /** 作者读自己的作品不受分级限制；上限缺失按最严处理，门禁的失败方向必须是收紧 */
    private static boolean readableBy(LiteratureChapterReader.ReadableChapterRow row, Long viewerId, ContentRating viewerRating) {
        if (viewerId != null && viewerId == row.authorId()) return true;
        return (viewerRating == null ? ContentRating.GENERAL : viewerRating).allows(row.rating());
    }
}
