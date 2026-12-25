package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.port.in.GetOwnedMediaAssetsUseCase;
import com.eypasoft.euframe.content.api.query.MediaAssetCatalogView;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MediaAssetCatalogControllerTest {

    @Test
    void rejectsAnonymousCatalogRequests() {
        GetOwnedMediaAssetsUseCase useCase = mock(GetOwnedMediaAssetsUseCase.class);
        MediaAssetCatalogController controller = new MediaAssetCatalogController(useCase);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> controller.list(null, null, MediaAssetStatus.READY, null, null, 30));

        assertEquals(401, exception.getStatus());
    }

    @Test
    void alwaysUsesOwnerFromAuthenticatedPrincipal() {
        GetOwnedMediaAssetsUseCase useCase = mock(GetOwnedMediaAssetsUseCase.class);
        AuthenticatedUser user = mock(AuthenticatedUser.class);
        when(user.getId()).thenReturn(42L);
        when(useCase.list(42L, MediaKind.IMAGE, MediaAssetStatus.READY, "cover", "cursor", 30))
                .thenReturn(new MediaAssetCatalogView.Page(List.of(), null));
        MediaAssetCatalogController controller = new MediaAssetCatalogController(useCase);

        controller.list(user, MediaKind.IMAGE, MediaAssetStatus.READY, "cover", "cursor", 30);
        controller.lookup(user, "1,2");

        verify(useCase).list(42L, MediaKind.IMAGE, MediaAssetStatus.READY, "cover", "cursor", 30);
        verify(useCase).lookup(42L, List.of("1", "2"));
    }
}
