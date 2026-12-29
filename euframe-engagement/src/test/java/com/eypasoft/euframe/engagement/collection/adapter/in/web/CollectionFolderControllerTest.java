package com.eypasoft.euframe.engagement.collection.adapter.in.web;

import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.engagement.collection.application.port.in.CollectionFolderUseCase;
import com.eypasoft.euframe.engagement.collection.domain.CollectionVisibility;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CollectionFolderControllerTest {
    @Test
    void folderEndpointsRequireAuthenticatedUserAndDelegateCorrectly() {
        var useCase = mock(CollectionFolderUseCase.class);
        var controller = new CollectionFolderController(useCase);
        var user = mock(AuthenticatedUser.class);
        when(user.getId()).thenReturn(9L);

        controller.listMine(user);
        controller.create(new CollectionFolderController.CreateFolderRequest("Art", "Ref", CollectionVisibility.PUBLIC), user);
        controller.update(12L, new CollectionFolderController.UpdateFolderRequest("Art 2", null, CollectionVisibility.PRIVATE), user);
        controller.delete(12L, user);
        controller.addArticle(12L, 88L, user);
        controller.removeArticle(12L, 88L, user);
        controller.membership(88L, user);

        verify(useCase).listMine(9L);
        verify(useCase).create(9L, "Art", "Ref", CollectionVisibility.PUBLIC);
        verify(useCase).update(9L, 12L, "Art 2", null, CollectionVisibility.PRIVATE);
        verify(useCase).delete(9L, 12L);
        verify(useCase).addArticle(9L, 12L, 88L);
        verify(useCase).removeArticle(9L, 12L, 88L);
        verify(useCase).getArticleMembership(9L, 88L);
    }

    @Test
    void anonymousUsersAreRejectedOnPrivateFolderEndpointsWhilePublicUserCollectionsAllowNullViewer() {
        var useCase = mock(CollectionFolderUseCase.class);
        var folderController = new CollectionFolderController(useCase);
        var userController = new UserCollectionsController(useCase);

        assertThatThrownBy(() -> folderController.listMine(null)).hasMessage("请先登录");
        assertThatThrownBy(() -> folderController.create(
                new CollectionFolderController.CreateFolderRequest("Art", null, CollectionVisibility.PRIVATE), null))
                .hasMessage("请先登录");
        verifyNoInteractions(useCase);

        userController.listByUser(42L, null);
        verify(useCase).listByOwner(42L, null);
    }
}
