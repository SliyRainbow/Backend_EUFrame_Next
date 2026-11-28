package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.exception.FailureReason;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.application.port.out.ArticleAccessReader;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ContentAccessPolicyTest {
    private final RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
    private final IdentityAccountDirectory accounts = mock(IdentityAccountDirectory.class);
    private final ArticleAccessReader articles = mock(ArticleAccessReader.class);
    private final ContentAccessPolicy policy = new ContentAccessPolicy(settings, accounts,
            new ViewerContentRatingService(id -> id == 3L ? Optional.of(ContentRating.ADULT) : Optional.empty()), articles);

    @Test
    void membersOnlyRequiresLoginWhileAdultRequiresTheIndependentPass() {
        viewer(2L, "USER");
        viewer(3L, "USER");
        article(ArticleVisibility.MEMBERS_ONLY, ContentRating.GENERAL);
        assertThat(policy.canRead(1L, null)).isFalse();
        assertThat(policy.canRead(1L, 2L)).isTrue();
        article(ArticleVisibility.MEMBERS_ONLY, ContentRating.ADULT);
        assertThat(policy.canRead(1L, 2L)).isFalse();
        assertThat(policy.canRead(1L, 3L)).isTrue();
    }

    @Test
    void closedChannelRetainsOwnerAndModeratorAccessButRejectsOrdinaryReaders() {
        viewer(1L, "USER");
        viewer(2L, "USER");
        viewer(4L, "EDITOR");
        article(ArticleVisibility.PUBLIC, ContentRating.GENERAL);
        when(settings.featureModules()).thenReturn(new RuntimeSettingsProvider.FeatureModules(true, true, true,
                false, true, true, true, true));
        assertThat(policy.canRead(1L, 1L)).isTrue();
        assertThat(policy.canRead(1L, 4L)).isTrue();
        assertThatThrownBy(() -> policy.requireReadable(1L, 2L)).isInstanceOfSatisfying(BusinessException.class,
                failure -> assertThat(failure.getReason()).isEqualTo(FailureReason.MODULE_DISABLED));
        assertThat(policy.canRead(1L, null)).isFalse();
    }

    @Test
    void privateWorksAndUnavailablePolicyNeverBecomePublic() {
        article(ArticleVisibility.PRIVATE, ContentRating.GENERAL);
        assertThat(policy.canRead(1L, null)).isFalse();
        article(ArticleVisibility.PUBLIC, ContentRating.GENERAL);
        when(settings.featureModules()).thenThrow(new BusinessException(503, "Policy unavailable"));
        assertThatThrownBy(() -> policy.canRead(1L, null)).isInstanceOfSatisfying(BusinessException.class,
                failure -> assertThat(failure.getStatus()).isEqualTo(503));
    }

    private void article(ArticleVisibility visibility, ContentRating rating) {
        when(articles.findPublished(1L)).thenReturn(Optional.of(new ArticleAccessReader.Subject(1L, ArticleType.LITERATURE, visibility, rating)));
    }

    private void viewer(long id, String role) {
        when(accounts.findById(id)).thenReturn(Optional.of(new IdentityAccountView(id, "reader", "Reader", "", "", role, 1, 0L, 1)));
    }
}
