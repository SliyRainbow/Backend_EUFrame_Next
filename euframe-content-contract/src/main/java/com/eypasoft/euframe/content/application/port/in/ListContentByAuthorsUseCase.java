package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.common.model.TimelineBound;
import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.util.Collection;
import java.util.List;

/** 若干作者公开发布的作品，按发布时间倒序：关注动态由它和论坛帖子合并而成。 */
public interface ListContentByAuthorsUseCase {

    /** 单次最多返回的条数；超出按此截断。 */
    int MAX_LIMIT = 100;

    /**
     * @param before       keyset 上界，null 表示从最新一条开始
     * @param viewerRating 查看者分级上限（经 GetViewerContentRatingUseCase 解析），缺失按最严处理
     */
    List<ContentFeedView.Item> listPublishedBy(
            Collection<Long> authorIds, TimelineBound before, int limit, ContentRating viewerRating
    );
}
