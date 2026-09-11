package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.in.GetPublicVideoEpisodeAccessUseCase;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Map;

@Repository
public class JdbcPublicVideoEpisodeAccessQuery implements GetPublicVideoEpisodeAccessUseCase {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcPublicVideoEpisodeAccessQuery(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean isPubliclyAccessible(long episodeId, ContentRating viewerRating) {
        if (episodeId <= 0) return false;
        ContentRating effectiveRating = viewerRating == null ? ContentRating.GENERAL : viewerRating;
        Boolean accessible = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM content.video_episode episode
                    JOIN content.article article ON article.id = episode.article_id
                    WHERE episode.id = :episodeId
                      AND article.article_type = 'VIDEO'
                      AND article.status = 'PUBLISHED'
                      AND article.visibility IN ('PUBLIC', 'UNLISTED')
                      AND article.deleted_at IS NULL
                      AND article.content_rating IN (:viewerRatings)
                )
                """, Map.of("episodeId", episodeId, "viewerRatings", effectiveRating.atMostNames()), Boolean.class);
        return Boolean.TRUE.equals(accessible);
    }
}
