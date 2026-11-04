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
                    JOIN content.article a ON a.id = episode.article_id
                    WHERE episode.id = :episodeId
                      AND a.article_type = 'VIDEO'
                      AND %s
                )
                """.formatted(ContentVisibilitySql.READABLE_TO_VIEWER),
                Map.of("episodeId", episodeId, "viewerRatings", effectiveRating.atMostNames()), Boolean.class);
        return Boolean.TRUE.equals(accessible);
    }
}
