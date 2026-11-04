package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.content.application.port.in.ContentReviewQuery;
import com.eypasoft.euframe.content.application.port.in.ManageContentUseCase;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AdminContentServiceTest {

    @Test
    void mapsApproveAndRejectActionsToContentContract() {
        ManageContentUseCase content = mock(ManageContentUseCase.class);
        AdminContentService service = new AdminContentService(content, mock(ContentReviewQuery.class));

        AdminDTO.ReviewRequest approve = new AdminDTO.ReviewRequest();
        approve.setAction("APPROVE");
        approve.setReason(null);
        approve.setVersion(2L);
        service.review(11L, approve, 7L);

        AdminDTO.ReviewRequest reject = new AdminDTO.ReviewRequest();
        reject.setAction("reject");
        reject.setReasonCode("COPYRIGHT");
        reject.setReason("copyright");
        reject.setVersion(3L);
        service.review(12L, reject, 7L);

        verify(content).review(11L, ManageContentUseCase.ReviewDecision.APPROVE, null, null, null, 2L, 7L);
        verify(content).review(12L, ManageContentUseCase.ReviewDecision.REJECT, "COPYRIGHT", "copyright", null, 3L, 7L);
    }

    @Test
    void mapsTakeDownAndDeletionToContentContract() {
        ManageContentUseCase content = mock(ManageContentUseCase.class);
        AdminContentService service = new AdminContentService(content, mock(ContentReviewQuery.class));
        AdminDTO.ContentActionRequest request = new AdminDTO.ContentActionRequest();
        request.setReasonCode("COPYRIGHT");
        request.setReason("未授权转载");
        request.setNote("读者举报");
        request.setVersion(5L);

        service.takeDown(11L, request, 7L);
        service.delete(12L, request, 7L);

        verify(content).takeDown(11L, "COPYRIGHT", "未授权转载", "读者举报", 5L, 7L);
        verify(content).delete(12L, "COPYRIGHT", "未授权转载", "读者举报", 5L, 7L);
    }

    @Test
    void mapsModeratorRevisionToContentContract() {
        ManageContentUseCase content = mock(ManageContentUseCase.class);
        AdminContentService service = new AdminContentService(content, mock(ContentReviewQuery.class));
        AdminDTO.ReviewRevisionRequest request = new AdminDTO.ReviewRevisionRequest();
        request.setTitle("revised title");
        request.setSummary("summary");
        request.setBodyHtml("<p>body</p>");
        request.setCoverAssetId(23L);
        request.setNote("fixed title and cover");
        request.setVersion(4L);

        service.revise(11L, request, 7L);

        verify(content).revise(11L, new ManageContentUseCase.ReviewRevision(
                "revised title", "summary", "<p>body</p>", 23L,
                List.of(), List.of(), List.of(), "fixed title and cover", 4L), 7L);
    }
}
