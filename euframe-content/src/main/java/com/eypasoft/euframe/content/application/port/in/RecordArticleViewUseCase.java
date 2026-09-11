package com.eypasoft.euframe.content.application.port.in;

public interface RecordArticleViewUseCase {

    /**
     * viewKey 非空时按 (viewer, 天) 去重计浏览；空则不计。
     * 只对已成功通过可见性与分级门禁的查看调用。
     */
    void recordView(long articleId, String viewKey);
}
