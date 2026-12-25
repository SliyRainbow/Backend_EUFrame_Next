package com.eypasoft.euframe.content.api;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.api.query.ContentAdministrationView;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.MediaKind;

import java.util.List;
import java.util.Optional;

/** 审核台读取：待审队列、一篇稿件的全部审核信息、按章或批量加载的小说正文。 */
public interface ContentReviewQuery {

    /** 待审队列：新投稿与已发布作品的修订稿排在一起，先提交的在前 */
    PageResult<ContentAdministrationView.QueueItem> queue(int page, int size);

    default PageResult<ContentAdministrationView.QueueItem> queue(
            ArticleType type,
            ContentAdministrationView.ReviewSubject subject,
            int page,
            int size
    ) {
        return queue(page, size);
    }

    Optional<ContentAdministrationView.ReviewDetail> detail(long articleId);

    /** 作品里当前这一版的某一章；修订稿里改过的章节随详情下发，不走这里 */
    Optional<ContentAdministrationView.ReviewChapter> chapter(long articleId, long chapterId);

    /**
     * 批量按章加载作品当前版本的章节正文，单次最多返回 20 章，按目录顺序排列。
     * 用于审核台多章连续流式审阅与修订稿线上基准对照，避免逐章请求产生 N+1 查询开销。
     */
    List<ContentAdministrationView.ReviewChapter> chapters(long articleId, List<Long> chapterIds);

    /**
     * 审核台在修订指定稿件时分页检索受控媒体库资产。
     *
     * <p>服务端直接根据 {@code articleId} 反查稿件原作者并强制执行作品级可见性边界，不接受外部传入任意用户标识。</p>
     */
    default Optional<ContentAdministrationView.ReviewMediaLibraryPage> mediaLibrary(
            long articleId,
            long reviewerId,
            ContentAdministrationView.ReviewMediaScope scope,
            List<MediaKind> kinds,
            String keyword,
            String cursor,
            int size
    ) {
        return Optional.empty();
    }
}
