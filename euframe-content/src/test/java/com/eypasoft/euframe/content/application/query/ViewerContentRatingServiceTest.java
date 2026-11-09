package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.application.port.out.ViewerAccessPassPort;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.junit.jupiter.api.Test;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;

class ViewerContentRatingServiceTest {
    private final ViewerAccessPassPort passes = mock(ViewerAccessPassPort.class);
    private final ViewerContentRatingService service = new ViewerContentRatingService(passes);

    @Test
    void guestsAndMembersWithoutAPassCanReadEveryNonAdultRating() {
        for (AuthenticatedAccount viewer : new AuthenticatedAccount[]{null, member("USER")}) {
            ContentRating ceiling = service.viewerRating(viewer);
            assertThat(ceiling.allows(ContentRating.GENERAL)).isTrue();
            assertThat(ceiling.allows(ContentRating.TEEN)).isTrue();
            assertThat(ceiling.allows(ContentRating.MATURE)).isTrue();
            assertThat(ceiling.allows(ContentRating.ADULT)).isFalse();
        }
    }

    @Test
    void onlyAnActiveAdultPassLiftsTheCeiling() {
        when(passes.activePassRating(7L)).thenReturn(Optional.of(ContentRating.ADULT));
        assertThat(service.viewerRating(member("USER"))).isEqualTo(ContentRating.ADULT);
        when(passes.activePassRating(7L)).thenReturn(Optional.empty());
        assertThat(service.viewerRating(member("USER"))).isEqualTo(ContentRating.MATURE);
        when(passes.activePassRating(7L)).thenReturn(Optional.of(ContentRating.TEEN));
        assertThat(service.viewerRating(member("USER"))).isEqualTo(ContentRating.MATURE);
    }

    @Test
    void guestsAndStaffDoNotQueryEntitlements() {
        service.viewerRating(null);
        assertThat(service.viewerRating(member("ADMIN"))).isEqualTo(ContentRating.ADULT);
        assertThat(service.viewerRating(member("EDITOR"))).isEqualTo(ContentRating.ADULT);
        verifyNoInteractions(passes);
    }

    private static AuthenticatedAccount member(String role) {
        AuthenticatedAccount account = mock(AuthenticatedAccount.class);
        when(account.getId()).thenReturn(7L);
        when(account.getRole()).thenReturn(role);
        return account;
    }
}
