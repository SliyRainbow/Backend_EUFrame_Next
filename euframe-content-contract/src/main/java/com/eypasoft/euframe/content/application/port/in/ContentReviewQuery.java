package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.application.query.ContentAdministrationView;

import java.util.Optional;

/** 审核台读取：待审队列、一篇稿件的全部审核信息、按章加载的小说正文。 */
public interface ContentReviewQuery {

    /** 待审队列：新投稿与已发布作品的修订稿排在一起，先提交的在前 */
    PageResult<ContentAdministrationView.QueueItem> queue(int page, int size);

    Optional<ContentAdministrationView.ReviewDetail> detail(long articleId);

    /** 作品里当前这一版的某一章；修订稿里改过的章节随详情下发，不走这里 */
    Optional<ContentAdministrationView.ReviewChapter> chapter(long articleId, long chapterId);
}
