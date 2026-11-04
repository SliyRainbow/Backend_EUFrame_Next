package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.util.List;

/** 按 id 取一批作品卡片：推荐结果、浏览历史都先定好顺序，再交给内容模块渲染。 */
public interface ListContentByIdsUseCase {

    /** 单次最多渲染的条数；超出按此截断。 */
    int MAX_IDS = 100;

    /**
     * 结果保持传入顺序；查看者看不到的（未公开发布、已删除、超出 viewerRating）直接略去，
     * 所以返回的可能比传入的少。
     *
     * @param viewerRating 查看者分级上限（经 GetViewerContentRatingUseCase 解析），缺失按最严处理
     */
    List<ContentFeedView.Item> listVisible(List<Long> articleIds, ContentRating viewerRating);
}
