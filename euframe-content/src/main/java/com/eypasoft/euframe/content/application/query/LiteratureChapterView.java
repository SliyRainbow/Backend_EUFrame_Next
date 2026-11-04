package com.eypasoft.euframe.content.application.query;

import java.time.Instant;

/** 小说章节按章读取的视图。id 一律转成字符串给前端（bigint 在 JS 里不安全）。 */
public final class LiteratureChapterView {

    private LiteratureChapterView() {
    }

    /**
     * 读者读一章。
     *
     * @param publishedAt       这一章首次对读者可见的时间，缺失时为 null
     * @param previousChapterId 按顺序的上一章，没有时为 null
     * @param nextChapterId     按顺序的下一章，没有时为 null
     */
    public record ReadableChapter(
            String id, String articleId, int position, String title, String bodyHtml, int wordCount,
            Instant publishedAt, Instant updatedAt, String previousChapterId, String nextChapterId
    ) { }

    /** 作者编辑作品时按需加载的一章正文（作品里当前的这一版）。 */
    public record ChapterBody(String id, String title, String bodyHtml, int wordCount) { }
}
