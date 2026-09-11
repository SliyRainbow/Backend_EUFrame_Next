package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.domain.model.ContentRating;

public interface GetPublicVideoEpisodeAccessUseCase {
    /**
     * Checks the episode and its owning article in one content boundary.
     * Episode-level endpoints must enforce the same content policy as the
     * article and media endpoints.
     */
    boolean isPubliclyAccessible(long episodeId, ContentRating viewerRating);
}
