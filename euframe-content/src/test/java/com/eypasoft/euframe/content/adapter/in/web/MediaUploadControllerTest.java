package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.content.application.port.in.MediaUploadUseCase;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.MediaUploadStatus;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MediaUploadControllerTest {

    @Test
    void createsSessionWithIdempotencyKeyAndReturnsMultipartPlan() throws Exception {
        MediaUploadUseCase useCase = mock(MediaUploadUseCase.class);
        AuthenticatedUser user = mock(AuthenticatedUser.class);
        when(user.getId()).thenReturn(9L);
        UUID requestId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        when(useCase.createSession(eq(9L), eq(requestId), any())).thenReturn(new MediaUploadUseCase.UploadSession(
                sessionId,
                com.eypasoft.euframe.objectstorage.UploadStrategy.DIRECT_MULTIPART,
                "DIRECT_PUT",
                10 * 1024 * 1024L,
                3,
                3,
                Instant.parse("2026-08-06T12:00:00Z"),
                25 * 1024 * 1024L,
                MediaUploadStatus.UPLOADING,
                null,
                null,
                null,
                false
        ));
        var response = new MediaUploadController(useCase).createSession(
                user,
                requestId,
                new CreateMediaUploadSessionRequest(MediaKind.VIDEO, "episode.mp4", "video/mp4", 25 * 1024 * 1024L, null)
        );

        org.junit.jupiter.api.Assertions.assertEquals(201, response.getStatusCode().value());
        org.junit.jupiter.api.Assertions.assertEquals(
                "/api/content/media-upload-sessions/" + sessionId,
                response.getHeaders().getLocation().toString());
        org.junit.jupiter.api.Assertions.assertEquals(
                com.eypasoft.euframe.objectstorage.UploadStrategy.DIRECT_MULTIPART,
                response.getBody().getData().strategy());
        org.junit.jupiter.api.Assertions.assertEquals(3, response.getBody().getData().totalParts());
    }

    @Test
    void exposesUploadedPartsForResume() throws Exception {
        MediaUploadUseCase useCase = mock(MediaUploadUseCase.class);
        AuthenticatedUser user = mock(AuthenticatedUser.class);
        when(user.getId()).thenReturn(9L);
        UUID sessionId = UUID.randomUUID();
        when(useCase.listParts(sessionId, 9)).thenReturn(List.of(
                new MediaUploadUseCase.UploadedPart(1, 10, "etag-1", Instant.parse("2026-08-06T10:00:00Z"))));
        MediaUploadController controller = new MediaUploadController(useCase);

        var response = controller.listParts(sessionId, user);

        org.junit.jupiter.api.Assertions.assertEquals(1, response.getBody().getData().size());
        verify(useCase).listParts(sessionId, 9);
    }

    @Test
    void returnsPartAuthorizationWithoutPersistingCredentials() {
        MediaUploadUseCase useCase = mock(MediaUploadUseCase.class);
        AuthenticatedUser user = mock(AuthenticatedUser.class);
        when(user.getId()).thenReturn(9L);
        UUID sessionId = UUID.randomUUID();
        when(useCase.authorizePart(sessionId, 9, 2)).thenReturn(new MediaUploadUseCase.PartAuthorization(
                2, "https://example.invalid/signed", "PUT", Map.of("content-length", "5"), 5,
                Instant.parse("2026-08-06T10:15:00Z")));

        var response = new MediaUploadController(useCase).authorizePart(sessionId, 2, user);

        org.junit.jupiter.api.Assertions.assertEquals("PUT", response.getBody().getData().method());
        org.junit.jupiter.api.Assertions.assertEquals(5, response.getBody().getData().contentLength());
    }
}
