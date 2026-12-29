package com.eypasoft.euframe.recommendation.history.application.port.in;

import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.recommendation.history.application.query.ViewHistoryView;

/** 自己的浏览历史：上报、翻看、删一条、清空。 */
public interface ManageViewHistoryUseCase {

    /**
     * 记一次浏览。关掉了历史记录、或这部作品查看者看不到（未公开、已删除、超出分级）时不记。
     *
     * @return 是否记下了
     */
    boolean record(long userId, long articleId, ContentRating viewerRating);

    /**
     * 按最近浏览时间倒序翻页。现在看不到的作品（下架、超出当前分级）不出现在结果里，
     * 但仍占着自己的位置：翻页照常往后走，恢复可见后它回到原处。
     */
    default ViewHistoryView.Page page(long userId, String cursor, int size, ContentRating viewerRating) {
        return page(userId, cursor, size, viewerRating, null, null);
    }

    /**
     * 按最近浏览时间倒序翻页，可选按内容类型与标题关键字过滤。
     */
    ViewHistoryView.Page page(long userId, String cursor, int size, ContentRating viewerRating,
                              ArticleType type, String keyword);

    void remove(long userId, long articleId);

    /** @return 删掉了几条 */
    int clear(long userId);
}
