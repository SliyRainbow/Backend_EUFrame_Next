package com.eypasoft.euframe.user.api;

/**
 * 成长任务触发入口。其他业务域（论坛发帖/回帖等）经装配层调用；
 * 任务规则（growth.task_rule）不存在或停用时静默跳过，幂等由 businessKey 保证。
 */
public interface GrowthTaskExecutor {
    void executeTask(Long userId, String taskCode);
}
