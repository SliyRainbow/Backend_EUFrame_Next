package com.eypasoft.euframe.config;

import com.eypasoft.euframe.forum.application.port.out.ForumGrowthPort;
import com.eypasoft.euframe.user.api.GrowthTaskExecutor;
import org.springframework.stereotype.Component;

/**
 * 论坛 → 成长任务桥接。主事务提交后尽力执行奖励，包含提交阶段的异常隔离。
 */
@Component
public class ForumGrowthAdapter implements ForumGrowthPort {
    private final GrowthTaskExecutor growth;
    private final AfterCommitSideEffects sideEffects;

    public ForumGrowthAdapter(GrowthTaskExecutor growth, AfterCommitSideEffects sideEffects) {
        this.growth = growth;
        this.sideEffects = sideEffects;
    }

    @Override
    public void fireTask(long userId, String taskCode) {
        sideEffects.run("forum-growth:" + taskCode, () -> growth.executeTask(userId, taskCode));
    }
}
