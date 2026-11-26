package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.content.domain.model.ContentRating;

public interface GetContentFeedUseCase {

    /**
     * @param sort         latest（首次发布时间）、trending（近期有效浏览与历史热度）或 curated（分区 Hero 编辑精选优先，不足位按热度补齐）
     * @param viewerRating 查看者分级上限（经 GetViewerContentRatingUseCase 解析），影响结果与缓存键
     * @param category     子分类 key（可选）；配合 type 使用，只返回该分区下关联了此子分类的文章，同样并入缓存键
     * @param seed         可选轮换种子，只配合 trending，在完整可见目录内按热度名次加权轮换；
     *                     后续页的种子随游标带回，不用再传
     */
    ContentFeedView.Page getFeed(
            String type, String sort, String cursor, int size, ContentRating viewerRating, String category, Long seed
    );
}
