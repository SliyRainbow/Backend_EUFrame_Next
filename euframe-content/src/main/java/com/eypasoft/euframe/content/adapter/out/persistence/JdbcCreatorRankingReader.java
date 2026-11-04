package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.out.CreatorRankingReader;
import com.eypasoft.euframe.content.application.query.ContentCreatorView;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 创作者热度 = 每篇作品的互动分 × 时间衰减，按作者求和。
 *
 * <pre>
 *   互动分 = 播放 + 点赞×5 + 评论×3 + 收藏×10
 *   衰减   = 0.5 ^ (发布天数 / 90)          —— 90 天折半，常更的人排在吃老本的人前面
 * </pre>
 * 两者的口径与作品热度排序共用，定义在 {@link ContentEngagementSql}。
 *
 * <p>只统计近 365 天发布的作品：再早的衰减到 1/16 以下，对名次几乎没有影响；截掉以后这条聚合
 * 走 idx_article_public_latest 的范围扫描，成本随近期发文量增长，而不是随全站历史增长。</p>
 */
@Repository
public class JdbcCreatorRankingReader implements CreatorRankingReader {

    private static final String TOP_CREATORS = """
            SELECT a.author_id,
                   count(*) AS works,
                   COALESCE(sum(s.view_count), 0) AS views,
                   COALESCE(sum(s.like_count), 0) AS likes
            FROM content.article a
            LEFT JOIN content.article_stat s ON s.article_id = a.id
            WHERE %s
              AND a.published_at >= now() - interval '365 days'
            GROUP BY a.author_id
            ORDER BY sum(%s
                         * power(0.5, extract(epoch FROM now() - a.published_at) / (86400 * %d))) DESC,
                     max(a.published_at) DESC,
                     a.author_id DESC
            LIMIT :limit
            """.formatted(ContentVisibilitySql.VISIBLE_TO_VIEWER, ContentEngagementSql.ENGAGEMENT,
                    ContentEngagementSql.HALF_LIFE_DAYS);

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcCreatorRankingReader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<ContentCreatorView> topCreators(int limit, ContentRating viewerRating) {
        return jdbc.query(TOP_CREATORS, new MapSqlParameterSource()
                        .addValue("viewerRatings", viewerRating.atMostNames())
                        .addValue("limit", limit),
                (rs, rowNumber) -> new ContentCreatorView(
                        rs.getLong("author_id"), rs.getInt("works"), rs.getLong("views"), rs.getLong("likes")));
    }
}
