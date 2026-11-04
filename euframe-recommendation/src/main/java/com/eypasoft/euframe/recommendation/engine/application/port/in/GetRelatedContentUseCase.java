package com.eypasoft.euframe.recommendation.engine.application.port.in;

import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.util.List;

/** 详情页的「相关推荐」：看了这部的人还看了什么、标签相近的、同一作者的，游客也能看。 */
public interface GetRelatedContentUseCase {

    int MAX_SIZE = 20;

    /**
     * @param viewerId 游客为 null；登录且开着个性化的人，会去掉他说过不感兴趣的作品与作者
     * @return 与首页信息流同一套卡片；这部作品本身看不到时为空
     */
    List<ContentFeedView.Item> related(Long viewerId, long articleId, int size, ContentRating viewerRating);
}
