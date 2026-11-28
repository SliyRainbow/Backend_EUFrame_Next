package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.admin.service.AdminContentService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class AdminContentControllerTest {

    @Test
    void rejectsReviewWhenAuthenticationPrincipalIsMissing() {
        AdminContentService service = mock(AdminContentService.class);
        AdminContentController controller = new AdminContentController(service);
        AdminDTO.ReviewRequest request = new AdminDTO.ReviewRequest();
        request.setAction("approve");

        var error = org.junit.jupiter.api.Assertions.assertThrows(BusinessException.class, () -> controller.reviewContent(9L, request, null));
        assertThat(error.getStatus()).isEqualTo(401);
        verifyNoInteractions(service);
    }
}
