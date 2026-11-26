package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.out.ContentDownloadReader;
import com.eypasoft.euframe.content.domain.model.ContentDownloadSettings;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.DownloadPolicy;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

@Repository
public class JdbcContentDownloadReader implements ContentDownloadReader {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcContentDownloadReader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public ContentDownloadSettings settings(long articleId) {
        var parameters = Map.of("articleId", articleId);
        var resources = jdbc.query("""
                SELECT asset_id, policy FROM content.article_download
                WHERE article_id = :articleId ORDER BY position, id
                """, parameters, (rs, row) -> new ContentDownloadSettings.Resource(
                rs.getLong("asset_id"), DownloadPolicy.valueOf(rs.getString("policy"))));
        var ebook = jdbc.query("SELECT download_policy FROM content.literature_article WHERE article_id = :articleId",
                parameters, (rs, row) -> DownloadPolicy.valueOf(rs.getString(1)));
        return new ContentDownloadSettings(resources, ebook.isEmpty() ? DownloadPolicy.ALLOW : ebook.getFirst());
    }

    @Override
    public List<Permission> readableReferences(long assetId, ContentRating rating, Long articleId, Long viewerId) {
        return jdbc.query("""
                SELECT a.id, a.author_id, d.policy
                FROM content.article_download d JOIN content.article a ON a.id = d.article_id
                WHERE d.asset_id = :assetId AND %s
                """.formatted(ContentVisibilitySql.READABLE_BY_MEMBER + " AND a.content_rating IN (:viewerRatings)")
                        + (articleId == null ? "" : " AND a.id = :articleId"),
                new MapSqlParameterSource().addValue("assetId", assetId).addValue("articleId", articleId)
                        .addValue("viewerId", viewerId == null ? 0L : viewerId)
                        .addValue("viewerRatings", (rating == null ? ContentRating.GENERAL : rating).atMostNames()),
                (rs, row) -> new Permission(rs.getLong("id"), rs.getLong("author_id"),
                        DownloadPolicy.valueOf(rs.getString("policy"))));
    }
}
