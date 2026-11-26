package com.eypasoft.euframe.config;

import com.eypasoft.euframe.content.application.port.in.GetPublicVideoEpisodeAccessUseCase;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.message.danmaku.application.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import org.springframework.stereotype.Component;

@Component
public class ContentVideoEpisodeAccessAdapter implements VideoEpisodeAccessGuard {

    private final GetPublicVideoEpisodeAccessUseCase access;
    private final GetViewerContentRatingUseCase viewerRatings;
    private final IdentityAccountDirectory accounts;

    public ContentVideoEpisodeAccessAdapter(
            GetPublicVideoEpisodeAccessUseCase access,
            GetViewerContentRatingUseCase viewerRatings,
            IdentityAccountDirectory accounts
    ) {
        this.access = access;
        this.viewerRatings = viewerRatings;
        this.accounts = accounts;
    }

    @Override
    public boolean canAccess(Long userId, Long episodeId) {
        if (episodeId == null) return false;
        var viewer = userId == null
                ? null
                : accounts.findById(userId).filter(account -> account.active()).orElse(null);
        return access.isPubliclyAccessible(episodeId, viewerRatings.viewerRating(viewer), viewer == null ? null : viewer.id());
    }
}
