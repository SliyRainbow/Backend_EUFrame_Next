package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.in.ReadPublicCatalog;
import com.eypasoft.euframe.content.application.query.ContentAccessPolicy;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
@Transactional(readOnly = true)
public class JdbcPublicCatalog implements ReadPublicCatalog {
    private static final String SELECT = """
            SELECT a.id, a.article_type, a.title, a.content_rating, a.published_at
            FROM content.article a WHERE a.published_at IS NOT NULL AND
            """ + ContentVisibilitySql.VISIBLE_TO_VIEWER;
    private static final RowMapper<Article> ARTICLE = (rs, row) -> new Article(rs.getString("id"),
            ArticleType.valueOf(rs.getString("article_type")), rs.getString("title"),
            ContentRating.valueOf(rs.getString("content_rating")), rs.getTimestamp("published_at").toInstant());

    private final NamedParameterJdbcTemplate jdbc;
    private final ContentAccessPolicy policy;

    public JdbcPublicCatalog(NamedParameterJdbcTemplate jdbc, ContentAccessPolicy policy) {
        this.jdbc = jdbc;
        this.policy = policy;
    }

    @Override
    public List<Article> list(ArticleType type, Instant beforeTime, long beforeId, int limit) {
        var params = parameters().addValue("limit", limit);
        String sql = SELECT + ContentVisibilitySql.enabledTypes(policy, params);
        if (type != null) {
            sql += " AND a.article_type = :type";
            params.addValue("type", type.name());
        }
        if (beforeTime != null) {
            sql += " AND (a.published_at, a.id) < (:beforeTime, :beforeId)";
            params.addValue("beforeTime", Timestamp.from(beforeTime)).addValue("beforeId", beforeId);
        }
        return jdbc.query(sql + " ORDER BY a.published_at DESC, a.id DESC LIMIT :limit", params, ARTICLE);
    }

    @Override
    public Optional<Article> find(long id) {
        var params = parameters().addValue("id", id);
        return jdbc.query(SELECT + " AND a.id = :id" + ContentVisibilitySql.enabledTypes(policy, params), params, ARTICLE)
                .stream().findFirst();
    }

    private static MapSqlParameterSource parameters() {
        return new MapSqlParameterSource("viewerRatings", ContentRating.MATURE.atMostNames());
    }
}
