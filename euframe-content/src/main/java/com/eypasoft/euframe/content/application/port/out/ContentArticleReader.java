package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.ContentArticle;

import java.util.Optional;

public interface ContentArticleReader {
    /** 按 id 读，不看发布状态与可见范围：作者编辑自己的作品时用。 */
    Optional<ContentArticle> findById(long articleId);

    /**
     * 只读别人拿着链接能打开的：已发布、公开或不公开列出、未删除、作者没被封禁。
     * 与列表、媒体、互动的门禁是同一条规则（ContentVisibilitySql.READABLE），不在应用层另写一份。
     */
    Optional<ContentArticle> findPubliclyReadable(long articleId);
}
