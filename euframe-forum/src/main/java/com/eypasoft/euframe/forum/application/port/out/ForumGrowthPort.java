package com.eypasoft.euframe.forum.application.port.out;

/**
 * 成长任务出站端口（发帖/回帖积分经验）。由 euframe-server 装配层桥接到 user 域；
 * 实现方必须自行吞掉异常——奖励失败绝不能中断发帖/回帖主流程。
 */
public interface ForumGrowthPort {
    String TASK_POST = "FORUM_POST";
    String TASK_REPLY = "FORUM_REPLY";
    /** 帖子被别人加分（奖励作者） */
    String TASK_TOPIC_SCORED = "FORUM_TOPIC_SCORED";
    /** 帖子被设为精华（奖励作者） */
    String TASK_TOPIC_FEATURED = "FORUM_TOPIC_FEATURED";

    void fireTask(long userId, String taskCode);
}
