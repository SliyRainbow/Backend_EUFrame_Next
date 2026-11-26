package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.domain.model.DownloadPolicy;
import com.eypasoft.euframe.content.application.port.out.GameDownloadLinkReader;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/** 可见性与分级谓词与媒体门禁同源（{@link ContentVisibilitySql}），作者本人另行放行以便自查链接。 */
@Repository
public class JdbcGameDownloadLinkReader implements GameDownloadLinkReader {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcGameDownloadLinkReader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<LinkSecret> findRevealable(long linkId, long viewerId, ContentRating viewerRating) {
        // 上限缺失按最严（GENERAL）处理：门禁的失败方向必须是收紧
        ContentRating effective = viewerRating == null ? ContentRating.GENERAL : viewerRating;
        return jdbc.query("""
                SELECT link.id, link.article_id, a.author_id, link.url, link.extraction_code, link.download_policy
                FROM content.game_download_link link
                JOIN content.article a ON a.id = link.article_id
                WHERE link.id = :linkId
                  AND a.deleted_at IS NULL
                  AND (a.author_id = :viewerId OR (%s))
                """.formatted(ContentVisibilitySql.READABLE_BY_MEMBER + " AND a.content_rating IN (:viewerRatings)"), new MapSqlParameterSource()
                .addValue("linkId", linkId).addValue("viewerId", viewerId)
                .addValue("viewerRatings", effective.atMostNames()), (rs, row) -> new LinkSecret(
                rs.getLong("id"), rs.getLong("article_id"), rs.getLong("author_id"), rs.getString("url"), rs.getString("extraction_code"),
                DownloadPolicy.valueOf(rs.getString("download_policy"))
        )).stream().findFirst();
    }
}
