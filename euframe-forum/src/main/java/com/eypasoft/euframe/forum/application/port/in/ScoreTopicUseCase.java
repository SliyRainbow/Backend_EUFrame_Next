package com.eypasoft.euframe.forum.application.port.in;

import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.Viewer;

/**
 * 帖子评分（加分 / 扣分）。
 *
 * 规则对齐老站（子比）：每人对同一帖累计不超过 ±{@link #PER_USER_LIMIT} 分，
 * 每次点击是 +1 / -1；反向点击先抵消（+3 的人点扣分变成 +2），归零时明细行删除。
 *
 * 与点赞的区别：点赞是布尔态、只表达"喜欢"；评分是有额度的强度表达，
 * 而且会累计进作者的"累计评分"，是老站唯一的公开声誉数字。
 */
public interface ScoreTopicUseCase {

    /** 单个用户对单个帖子的评分上限（老站 bbs_user_score_extra_max 默认值）。 */
    int PER_USER_LIMIT = 5;

    /**
     * @param delta 只接受 +1 / -1
     * @return 打分后的帖子总分与我的净分
     */
    ScoreState rate(long topicId, Viewer viewer, int delta);

    /** 某人名下所有帖子的评分之和（个人主页展示的"累计评分"）。 */
    long authorTotal(long authorId);

    record ScoreState(int total, int mine) { }
}
