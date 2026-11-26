package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.in.GetPublicVideoEpisodeAccessUseCase;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Map;
import com.eypasoft.euframe.content.application.query.ContentAccessPolicy;

@Repository
public class JdbcPublicVideoEpisodeAccessQuery implements GetPublicVideoEpisodeAccessUseCase {

    private final NamedParameterJdbcTemplate jdbc;
    private final ContentAccessPolicy access;

    public JdbcPublicVideoEpisodeAccessQuery(NamedParameterJdbcTemplate jdbc, ContentAccessPolicy access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    @Override
    public boolean isPubliclyAccessible(long episodeId, ContentRating viewerRating, Long viewerId) {
        if (episodeId <= 0) return false;
        ContentRating effectiveRating = viewerRating == null ? ContentRating.GENERAL : viewerRating;
        var articles = jdbc.queryForList("""
                    SELECT a.id
                    FROM content.video_episode episode
                    JOIN content.article a ON a.id = episode.article_id
                    WHERE episode.id = :episodeId
                      AND a.article_type = 'VIDEO'
                      AND %s
                """.formatted(ContentVisibilitySql.READABLE_BY_MEMBER + " AND a.content_rating IN (:viewerRatings)"),
                Map.of("episodeId", episodeId, "viewerRatings", effectiveRating.atMostNames(),
                        "viewerId", viewerId == null ? 0L : viewerId), Long.class);
        return !articles.isEmpty() && access.canRead(articles.getFirst(), viewerId);
    }
}
