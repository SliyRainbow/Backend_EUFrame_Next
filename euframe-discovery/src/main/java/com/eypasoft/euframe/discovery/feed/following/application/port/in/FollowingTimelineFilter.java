package com.eypasoft.euframe.discovery.feed.following.application.port.in;

import com.eypasoft.euframe.discovery.feed.following.domain.TimelineSource;

/**
 * 关注动态的筛选条件。两项可以叠加，比如「只看 TA 的帖子」。
 *
 * <p>游标按位置定义，与筛选无关：换筛选后沿用旧游标也不会错位，只是前端换筛选时本就从头取。</p>
 *
 * @param source   只看某一种来源（作品 / 帖子）；null 表示全部
 * @param authorId 只看某一位关注的人；null 表示全部。不在关注列表里的人不属于关注动态，结果为空
 */
public record FollowingTimelineFilter(TimelineSource source, Long authorId) {
    public static final FollowingTimelineFilter ALL = new FollowingTimelineFilter(null, null);

    public boolean includes(TimelineSource candidate) {
        return source == null || source == candidate;
    }
}
