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

    /** 物化表别名 {@code ts} 的近期热度列（有近期浏览时使用）。 */
    static final String RECENT_SCORE_COLUMN = "ts.recent_trending_score";

    /** 物化表别名 {@code ts} 的历史热度列（范围无近期浏览时回退使用）。 */
    static final String HISTORICAL_SCORE_COLUMN = "ts.historical_trending_score";

    /**
     * 近期热度分公式（供批量刷新任务写入 {@code content.article_trending_score.recent_trending_score}）：
     * {@code rv} 为 30 天 7 天半衰期衰减浏览聚合，{@code s} 为 {@code content.article_stat}。
     */
    static final String RECENT_TRENDING_SCORE = "ln(1 + COALESCE(rv.views, 0)::float8)"
            + " + 0.2 * ln((1 + " + ENGAGEMENT + ")::float8) / (1 + ln((1 + " + ENGAGEMENT + ")::float8))";

    /**
     * 历史热度分公式（供批量刷新任务写入 {@code content.article_trending_score.historical_trending_score}）：
     * 草稿阶段 {@code published_at} 可能为空，回退为 0 保证非空约束成立。
     */
    static final String HISTORICAL_TRENDING_SCORE = "COALESCE(ln((1 + " + ENGAGEMENT + ")::float8)"
            + " + :decayPerSecond * extract(epoch FROM b.published_at)::float8, 0::float8)";

    /** 构造给定可见范围与筛选条件下是否存在近期浏览的快速 {@code EXISTS} 查询（走部分索引）。 */
    static String hasRecentViewsSql(CharSequence whereClause) {
        return "SELECT EXISTS (SELECT 1 FROM content.article_trending_score ts"
                + " JOIN content.article a ON a.id = ts.article_id"
                + " WHERE ts.has_recent_views = TRUE AND " + whereClause + ")";
    }

    private ContentEngagementSql() { }
}
