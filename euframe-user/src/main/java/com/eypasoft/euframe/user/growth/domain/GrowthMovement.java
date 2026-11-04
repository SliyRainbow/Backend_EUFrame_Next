package com.eypasoft.euframe.user.growth.domain;

/**
 * 一次经验变更的结果。
 *
 * @param before 变更前经验
 * @param delta  经验增减
 * @param result 变更后的账户（等级已按新经验重算）
 */
public record GrowthMovement(long before, long delta, GrowthAccount result) {
    public GrowthMovement {
        if (before + delta != result.experience()) {
            throw new IllegalStateException("growth movement must balance: before + delta = after");
        }
    }

    public long after() {
        return result.experience();
    }

    /** 本次变更是否跨过了等级线，调用方据此决定要不要发升级通知。 */
    public boolean leveledUp(int levelBefore) {
        return result.level() > levelBefore;
    }
}
