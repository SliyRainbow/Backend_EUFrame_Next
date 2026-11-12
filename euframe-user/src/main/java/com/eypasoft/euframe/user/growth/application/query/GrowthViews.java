package com.eypasoft.euframe.user.growth.application.query;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

public final class GrowthViews {
    private GrowthViews() { }

    // === 签到相关 ===

    /**
     * 签到日历视图：覆盖一个具体月份的所有签到状态、当月所在循环奖励配置以及下一次奖励预览。
     * 这一份 VO 给前端日历组件直接消费，前端无需自己计算 firstDayOfWeek、daysInMonth 之类的边界。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SignInCalendarVO {
        private int year;
        private int month;                    // 1..12
        private int daysInMonth;
        /** 当月 1 号是周几（周一=1..周日=7） */
        private int firstDayOfWeekMonday;
        /** 当月 1 号是周几（周日=1..周六=7），便于前端按周日开头排版 */
        private int firstDayOfWeekSunday;
        /** 今天落在 month 内的日号；不是当月时为 0 */
        private int todayDay;
        /** 该月已签到的日号列表（升序） */
        private List<Integer> signedDays;
        private boolean signedToday;
        private int continueDays;
        /** 下一次签到落在循环的第几天（用来高亮 cycleRewards） */
        private int nextCycleDay;
        private int nextRewardPoints;
        private int nextRewardExp;
        /** 循环奖励配置（来自 SignInConfig，按 dayNumber 升序） */
        private List<CycleRewardVO> cycleRewards;
    }

    /**
     * 单次签到结果：仅包含此次发生的事实，前端用来做"+X 积分 / +Y 经验"反馈、
     * 并把当前日号写进本地缓存的 signedDays。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SignInResultVO {
        /** ISO yyyy-MM-dd 格式的签到日 */
        private String signInDate;
        private int cycleDay;
        private int rewardPoints;
        private int rewardExp;
        private int continueDays;
    }

    /**
     * 循环奖励配置的展示视图（SignInConfig 的镜像，去掉 extraReward 等暂不暴露字段）。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CycleRewardVO {
        private int dayNumber;
        private int rewardPoints;
        private int rewardExp;
        private boolean isCycleEnd;
    }

    // === 成长中心聚合数据 ===

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UserGrowthStatsVO {
        // 基础信息
        private int currentLevel;
        private long currentExp;
        private long nextLevelExp;   // 升级所需经验 (满级时可能等于当前经验)
        private long expToNextLevel; // 还差多少经验

        // 任务列表
        private List<TaskProgressVO> dailyTasks;
        private List<TaskProgressVO> onceTasks;

        // 最近记录
        private List<ExpLogVO> recentLogs;

        // 等级规则表 (用于图表)
        private List<LevelRuleVO> levelRules;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TaskProgressVO {
        private String name;
        private String description;
        private int rewardExp;
        private int rewardPoints;
        private int doneCount;      // 已完成次数
        private int totalCount;     // 总次数限制 (0为无限)
        private boolean isFinished; // 是否已完成
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ExpLogVO {
        private String description;
        private long changeExp;
        private String createTime;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LevelRuleVO {
        private int level;
        private int minExp;
    }
}
