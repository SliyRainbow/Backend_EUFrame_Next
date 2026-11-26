package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.port.in.ManageChannelHeroPicksUseCase;
import com.eypasoft.euframe.content.application.port.in.ManageChannelHeroPicksUseCase.ChannelPicks;
import com.eypasoft.euframe.content.application.port.in.ManageChannelHeroPicksUseCase.WritePick;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AdminChannelHeroPicksControllerTest {
    @Test
    void unauthenticatedCallerCannotSubmitChannelHeroPicks() {
        var useCase = mock(ManageChannelHeroPicksUseCase.class);
        var controller = new AdminChannelHeroPicksController(useCase);
        var request = new AdminChannelHeroPicksController.WriteRequest(
                0L, List.of(new AdminChannelHeroPicksController.PickInput(9L, "推荐语"))
        );

        assertThatThrownBy(() -> controller.replaceChannelPicks(ArticleType.VIDEO, request, null))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(401);
        verifyNoInteractions(useCase);
    }

    @Test
    void delegatesSixtyFourBitArticleIdsAndEditorIdentityToUseCase() {
        var useCase = mock(ManageChannelHeroPicksUseCase.class);
        var controller = new AdminChannelHeroPicksController(useCase);
        long largeArticleId = 9007199254740993L;
        AuthenticatedUser editor = new IdentityAccountView(
                42L, "editor", "Editor", "", "", "EDITOR", 1, 1L, 1
        );
        ChannelPicks expected = new ChannelPicks(ArticleType.GAME, 6, 5L, List.of());
        when(useCase.replaceChannelPicks(
                ArticleType.GAME, List.of(new WritePick(largeArticleId, "编辑推荐")), 4L, 42L
        )).thenReturn(expected);

        var response = controller.replaceChannelPicks(
                ArticleType.GAME,
                new AdminChannelHeroPicksController.WriteRequest(
                        4L, List.of(new AdminChannelHeroPicksController.PickInput(largeArticleId, "编辑推荐"))
                ),
                editor
        );

        assertThat(response.getCode()).isEqualTo(200);
        assertThat(response.getData()).isEqualTo(expected);
        verify(useCase).replaceChannelPicks(
                ArticleType.GAME, List.of(new WritePick(largeArticleId, "编辑推荐")), 4L, 42L
        );
    }
}
