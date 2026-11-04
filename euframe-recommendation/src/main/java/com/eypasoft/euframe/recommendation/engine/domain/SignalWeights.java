package com.eypasoft.euframe.recommendation.engine.domain;

import java.time.Duration;
import java.time.Instant;

/**
 * 隐式反馈的强度与时间衰减。
 *
 * <pre>
 *   权重 = 种类基数 × 0.5 ^ (距今天数 / 60)
 *   基数：浏览 1（每多打开一天 +0.5，最多 +2）、评论 3、点赞 3、收藏 5
 * </pre>
 *
 * <p>梯度对照业界常见的「浏览 &lt; 评论 ≈ 点赞 &lt; 收藏」：越主动、越有成本的动作越能说明喜欢。
 * 半衰期 60 天比热度的 90 天短——兴趣比作品热度变得快，两个月前的点赞只算一半。</p>
 */
public final class SignalWeights {
    static final double VIEW = 1.0;
    static final double REPEAT_VIEW_BONUS = 0.5;
    static final int MAX_REPEAT_BONUS_DAYS = 4;
    static final double COMMENT = 3.0;
    static final double LIKE = 3.0;
    static final double FAVORITE = 5.0;
    static final double HALF_LIFE_DAYS = 60;

    private static final double SECONDS_PER_DAY = 86_400.0;

    private SignalWeights() { }

    public static double of(Interaction interaction, Instant now) {
        double base = switch (interaction.kind()) {
            case VIEW -> VIEW + REPEAT_VIEW_BONUS * Math.min(interaction.repeatDays() - 1, MAX_REPEAT_BONUS_DAYS);
            case COMMENT -> COMMENT;
            case LIKE -> LIKE;
            case FAVORITE -> FAVORITE;
        };
        // 时刻晚于 now（时钟偏差）按刚发生处理，不让权重超过基数
        double ageDays = Math.max(0, Duration.between(interaction.at(), now).toSeconds()) / SECONDS_PER_DAY;
        return base * Math.pow(0.5, ageDays / HALF_LIFE_DAYS);
    }
}
