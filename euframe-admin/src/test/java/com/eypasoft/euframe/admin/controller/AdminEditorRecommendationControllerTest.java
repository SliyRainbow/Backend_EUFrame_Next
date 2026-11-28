package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.in.ManageEditorRecommendationUseCase;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class AdminEditorRecommendationControllerTest {
    @Test
    void noPrincipalCannotSubmitOrSpoofAnEditor() {
        var service = mock(ManageEditorRecommendationUseCase.class);
        var controller = new AdminEditorRecommendationController(service);
        var error = org.junit.jupiter.api.Assertions.assertThrows(BusinessException.class,
                () -> controller.update(9L, new AdminEditorRecommendationController.WriteRequest("note", 0), null));
        assertThat(error.getStatus()).isEqualTo(401);
        verifyNoInteractions(service);
    }
}
