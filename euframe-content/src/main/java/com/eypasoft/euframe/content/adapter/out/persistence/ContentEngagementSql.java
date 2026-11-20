package com.eypasoft.euframe.content.adapter.out.persistence;

/**
 * 作品热度的统一口径：创作者榜与热度排序共用，改权重或半衰期只改这里。
 * SQL 片段里 {@code a} 指 content.article，{@code s} 指 content.article_stat（可能 LEFT JOIN 不到）。
 */
final class ContentEngagementSql {

    /** 互动分：播放 + 点赞×5 + 评论×3 + 收藏×10。越主动的反馈权重越高。 */
    static final String ENGAGEMENT = "(COALESCE(s.view_count, 0) + 5 * COALESCE(s.like_count, 0)"
            + " + 3 * COALESCE(s.comment_count, 0) + 10 * COALESCE(s.favorite_count, 0))";

    /**
     * 热度半衰期（天）：晚发 90 天的作品，只要一半的互动就能排得一样高。
     * 取值依据开发库的实测：30 天时一年内的作品占满前几页、老作品排到 460 名开外；
     * 365 天时与累计播放量几乎一样、新作品排到 360 名开外；90 天时近三个月的作品全在前 15，其余是近一年的。
     */
    static final int HALF_LIFE_DAYS = 90;

    /** 每秒的衰减率 ln2 / 半衰期，绑定为 {@code :decayPerSecond}。 */
    static final double DECAY_PER_SECOND = Math.log(2) / (HALF_LIFE_DAYS * 86_400.0);

    /**
     * 与时间无关的热度排序键：ln(1 + 互动分) + ln2 × 发布时刻 / 半衰期。
     *
     * <p>按「互动分 × 0.5^(年龄 / 半衰期)」排序，等价于把所有作品同乘一个随时间变化的公共因子，
     * 所以可以改写成只和作品自身有关的形式：排序键不随时间漂移、只在互动数变化时变化，
     * keyset 翻页与第一页缓存因此成立。全程 float8：游标里存的是 Java double，两边必须是同一个精确值。</p>
     */
    static final String TRENDING_KEY = "(ln((1 + " + ENGAGEMENT + ")::float8)"
            + " + :decayPerSecond * extract(epoch FROM a.published_at)::float8)";

    /** 最近三十个业务日的有效浏览，七天半衰期；只读取聚合行，不扫描浏览者去重明细。 */
    static final String RECENT_VIEWS_JOIN = """
             LEFT JOIN (
                 SELECT article_id, sum(view_count * power(0.5, (:rankingDay - viewed_on)::float8 / 7)) AS views
                 FROM content.article_view_daily
                 WHERE viewed_on BETWEEN :rankingDay - 29 AND :rankingDay
                 GROUP BY article_id
             ) recent_views ON recent_views.article_id = a.id
            """;

    /** 有近期浏览的范围优先使用近期信号；新部署且尚无近期样本时沿用历史热度。 */
    static final String CURRENT_TRENDING_KEY = "CASE WHEN sum(COALESCE(recent_views.views, 0)) OVER () > 0"
            + " THEN ln(1 + COALESCE(recent_views.views, 0))"
            + " + 0.2 * ln((1 + " + ENGAGEMENT + ")::float8) / (1 + ln((1 + " + ENGAGEMENT + ")::float8))"
            + " ELSE " + TRENDING_KEY + " END";

    private ContentEngagementSql() { }
}
