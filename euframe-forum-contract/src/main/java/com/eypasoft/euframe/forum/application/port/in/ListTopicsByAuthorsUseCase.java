package com.eypasoft.euframe.forum.application.port.in;

import com.eypasoft.euframe.common.model.TimelineBound;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.forum.application.query.ForumTopicCardView;

import java.util.Collection;
import java.util.List;

/** 若干作者已发布的帖子，按发布时间倒序：关注动态由它和作品合并而成。 */
public interface ListTopicsByAuthorsUseCase {

    /** 单次最多返回的条数；超出按此截断。 */
    int MAX_LIMIT = 100;

    /**
     * 查看者进不去的版块（登录可见 / VIP 可见）里的帖子不会出现，规则与论坛帖子流相同。
     *
     * @param before keyset 上界，null 表示从最新一条开始
     */
    List<ForumTopicCardView> listPublishedBy(
            Collection<Long> authorIds, TimelineBound before, int limit, ForumSearchViewer viewer
    );
}
