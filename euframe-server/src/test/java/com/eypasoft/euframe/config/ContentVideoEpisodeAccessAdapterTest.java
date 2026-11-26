package com.eypasoft.euframe.config;

import com.eypasoft.euframe.content.application.port.in.GetPublicVideoEpisodeAccessUseCase;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContentVideoEpisodeAccessAdapterTest {

    @Test
    void resolvesTheAuthenticatedViewerBeforeCheckingEpisodeRating() {
        var access = mock(GetPublicVideoEpisodeAccessUseCase.class);
        var ratings = mock(GetViewerContentRatingUseCase.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var viewer = new IdentityAccountView(42L, "user42", "User 42", "", "", "USER", 1, 0L, 1);
        when(accounts.findById(42L)).thenReturn(Optional.of(viewer));
        when(ratings.viewerRating(viewer)).thenReturn(ContentRating.ADULT);
        when(access.isPubliclyAccessible(7L, ContentRating.ADULT, 42L)).thenReturn(true);

        var adapter = new ContentVideoEpisodeAccessAdapter(access, ratings, accounts);

        assertThat(adapter.canAccess(42L, 7L)).isTrue();
        verify(access).isPubliclyAccessible(7L, ContentRating.ADULT, 42L);
    }

    @Test
    void usesTheGuestRatingForAnonymousEpisodeRequests() {
        var access = mock(GetPublicVideoEpisodeAccessUseCase.class);
        var ratings = mock(GetViewerContentRatingUseCase.class);
        var accounts = mock(IdentityAccountDirectory.class);
        when(ratings.viewerRating(null)).thenReturn(ContentRating.GENERAL);
        when(access.isPubliclyAccessible(7L, ContentRating.GENERAL, null)).thenReturn(false);

        var adapter = new ContentVideoEpisodeAccessAdapter(access, ratings, accounts);

        assertThat(adapter.canAccess(null, 7L)).isFalse();
        verify(access).isPubliclyAccessible(7L, ContentRating.GENERAL, null);
    }
}
