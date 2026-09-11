package com.eypasoft.euframe.config;

import com.eypasoft.euframe.forum.application.port.out.ForumGrowthPort;
import com.eypasoft.euframe.user.api.GrowthTaskExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 论坛 → 成长任务桥接。REQUIRES_NEW 隔离奖励事务并吞掉全部异常：
 * 积分发放失败绝不能连累发帖/回帖主流程（含把外层事务标记为 rollback-only）。
 */
@Component
public class ForumGrowthAdapter implements ForumGrowthPort {
    private static final Logger log = LoggerFactory.getLogger(ForumGrowthAdapter.class);

    private final GrowthTaskExecutor growth;

    public ForumGrowthAdapter(GrowthTaskExecutor growth) {
        this.growth = growth;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void fireTask(long userId, String taskCode) {
        try {
            growth.executeTask(userId, taskCode);
        } catch (RuntimeException failure) {
            log.warn("forum growth task {} for user {} failed: {}", taskCode, userId, failure.getMessage());
        }
    }
}
