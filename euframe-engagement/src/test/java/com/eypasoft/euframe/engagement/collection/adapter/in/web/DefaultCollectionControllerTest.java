package com.eypasoft.euframe.engagement.collection.adapter.in.web;

import com.eypasoft.euframe.engagement.collection.application.port.in.DefaultCollectionUseCase;
import com.eypasoft.euframe.engagement.collection.domain.CollectionVisibility;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DefaultCollectionControllerTest {
    @Test
    void settingsOnlyUseTheAuthenticatedOwner() {
        var useCase = mock(DefaultCollectionUseCase.class);
        var controller = new DefaultCollectionController(useCase);
        var user = mock(AuthenticatedUser.class);
        when(user.getId()).thenReturn(7L);

        controller.settings(user);
        controller.updateSettings(new DefaultCollectionController.SettingsRequest(CollectionVisibility.PUBLIC), user);

        verify(useCase).getSettings(7L);
        verify(useCase).updateSettings(7L, CollectionVisibility.PUBLIC);
    }

    @Test
    void anonymousUsersCannotReadOrChangeCollectionSettings() {
        var useCase = mock(DefaultCollectionUseCase.class);
        var controller = new DefaultCollectionController(useCase);

        assertThatThrownBy(() -> controller.settings(null)).hasMessage("请先登录");
        assertThatThrownBy(() -> controller.updateSettings(
                new DefaultCollectionController.SettingsRequest(CollectionVisibility.PUBLIC), null)).hasMessage("请先登录");
        verifyNoInteractions(useCase);
    }
}
