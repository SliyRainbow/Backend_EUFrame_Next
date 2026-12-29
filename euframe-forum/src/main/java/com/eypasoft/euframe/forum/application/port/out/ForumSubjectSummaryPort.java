package com.eypasoft.euframe.forum.application.port.out;

/** 社区话题发现汇总表刷新端口。 */
public interface ForumSubjectSummaryPort {
    /**
     * 按三个可见性层级（PUBLIC / SIGNIN / VIP）重算并同步 {@code forum.subject_discovery_summary}，
     * 仅更新发生变化的汇总行并清理已无可见帖子的陈旧汇总行。
     *
     * @return 本次新增/更新与清理的总行数
     */
    int refreshSubjectDiscoverySummary();
}
