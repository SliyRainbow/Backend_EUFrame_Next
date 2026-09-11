package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.content.domain.model.ContentRating;

public interface GetContentFeedUseCase {

    /**
     * @param viewerRating 查看者分级上限（经 GetViewerContentRatingUseCase 解析），影响结果与缓存键
     * @param category     子分类 key（可选）；配合 type 使用，只返回该分区下关联了此子分类的文章，同样并入缓存键
     */
    ContentFeedView.Page getFeed(
            String type, String sort, String cursor, int size, ContentRating viewerRating, String category
    );
}
