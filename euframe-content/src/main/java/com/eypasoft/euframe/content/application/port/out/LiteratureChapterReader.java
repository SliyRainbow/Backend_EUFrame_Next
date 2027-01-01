package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.application.query.LiteratureChapterView;
import com.eypasoft.euframe.content.api.model.ContentRating;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 按章读正文：读者读一章，以及作者编辑、审核员审稿时按需或批量加载章节。 */
public interface LiteratureChapterReader {

    /**
     * 属于这部作品、作品对别人可读（不看分级）的章节。分级由调用方按读者判定。
     */
    Optional<ReadableChapterRow> findReadable(long articleId, long chapterId);

    /**
     * 未删除作品里的一章，不看作品是否发布；作品归不归当前用户、是不是审核员，由调用方判定。
     */
    Optional<ChapterBodyRow> findBody(long articleId, long chapterId);

    /**
     * 批量读取未删除作品中指定章节的正文，按章节在作品内的目录顺序升序返回。
     */
    List<LiteratureChapterView.ChapterBody> findBodies(long articleId, Collection<Long> chapterIds);

    /**
     * 批量读取未删除作品中指定章节的正文，按章节 ID 映射为正文 HTML。
     */
    default Map<Long, String> findBodyMap(long articleId, Collection<Long> chapterIds) {
        if (chapterIds == null || chapterIds.isEmpty()) return Map.of();
        List<LiteratureChapterView.ChapterBody> views = findBodies(articleId, chapterIds);
        if (views == null || views.isEmpty()) return Map.of();
        Map<Long, String> result = new HashMap<>(views.size());
        for (LiteratureChapterView.ChapterBody view : views) {
            result.put(Long.parseLong(view.id()), view.bodyHtml());
        }
        return result;
    }

    /**
     * @param authorId 作品作者：作者本人读自己的作品不受分级限制
     * @param rating   作品的分级
     */
    record ReadableChapterRow(LiteratureChapterView.ReadableChapter chapter, long authorId, ContentRating rating) { }

    record ChapterBodyRow(LiteratureChapterView.ChapterBody chapter, long authorId) { }
}
