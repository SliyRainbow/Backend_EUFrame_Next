package com.eypasoft.euframe.discovery.feed.following.application.port.in;

import com.eypasoft.euframe.discovery.feed.following.application.query.FollowingTimelineView;

/** 关注动态：关注的人发布的作品与帖子，按发布时间倒序合并成一条时间线。 */
public interface GetFollowingTimelineUseCase {

    /**
     * @param cursor 上一页返回的 nextCursor；null 或空串从最新一条开始
     * @param filter 来源与作者筛选；null 等同于 {@link FollowingTimelineFilter#ALL}
     */
    FollowingTimelineView.Page timeline(FollowingViewer viewer, String cursor, int size, FollowingTimelineFilter filter);
}
