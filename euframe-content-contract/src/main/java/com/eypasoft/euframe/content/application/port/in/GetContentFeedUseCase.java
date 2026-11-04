package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.content.domain.model.ContentRating;

public interface GetContentFeedUseCase {

    /**
     * @param sort         latest（按发布时间）/ popular（累计播放量）/ trending（随时间衰减的热度，首页「推荐」）
     * @param viewerRating 查看者分级上限（经 GetViewerContentRatingUseCase 解析），影响结果与缓存键
     * @param category     子分类 key（可选）；配合 type 使用，只返回该分区下关联了此子分类的文章，同样并入缓存键
     * @param seed         「换一换」的随机种子（可选，只配合 trending）：在热度前列里按名次加权随机排一遍；
     *                     后续页的种子随游标带回，不用再传
     */
    ContentFeedView.Page getFeed(
            String type, String sort, String cursor, int size, ContentRating viewerRating, String category, Long seed
    );
}
