package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.port.in.MediaUploadUseCase;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.UUID;

/** 投稿媒体分片上传 REST 入口。 */
@RestController
@RequestMapping("/api/v1/media/uploads")
public class MediaUploadController {

    private final MediaUploadUseCase useCase;

    public MediaUploadController(MediaUploadUseCase useCase) {
        this.useCase = useCase;
    }

    @PostMapping(produces = "application/json")
    public ResponseEntity<ApiData<MediaUploadUseCase.UploadSession>> createSession(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader("Idempotency-Key") UUID idempotencyKey,
            @Valid @RequestBody CreateMediaUploadSessionRequest request
    ) {
        MediaUploadUseCase.UploadSession session = useCase.createSession(
                AuthenticatedPrincipals.requireUserId(user, "请先登录"), idempotencyKey, request.toCommand());
        ApiData<MediaUploadUseCase.UploadSession> body = new ApiData<>(session);
        if (session.replayed()) return ResponseEntity.ok(body);
        return ResponseEntity.created(URI.create(
                "/api/v1/media/uploads/" + session.sessionId())).body(body);
    }

    @GetMapping(value = "/{sessionId}", produces = "application/json")
    public ResponseEntity<ApiData<MediaUploadUseCase.UploadSession>> getSession(
            @PathVariable UUID sessionId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return ResponseEntity.ok(new ApiData<>(useCase.getSession(sessionId, AuthenticatedPrincipals.requireUserId(user, "请先登录"))));
    }

    @GetMapping(value = "/{sessionId}/parts", produces = "application/json")
    public ResponseEntity<ApiData<List<MediaUploadUseCase.UploadedPart>>> listParts(
            @PathVariable UUID sessionId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return ResponseEntity.ok(new ApiData<>(useCase.listParts(sessionId, AuthenticatedPrincipals.requireUserId(user, "请先登录"))));
    }

    @PostMapping(value = "/{sessionId}/parts/{partNumber}/authorization", produces = "application/json")
    public ResponseEntity<ApiData<MediaUploadUseCase.PartAuthorization>> authorizePart(
            @PathVariable UUID sessionId,
            @PathVariable int partNumber,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return ResponseEntity.ok(new ApiData<>(
                useCase.authorizePart(sessionId, AuthenticatedPrincipals.requireUserId(user, "请先登录"), partNumber)));
    }

    @PutMapping(value = "/{sessionId}/parts/{partNumber}", produces = "application/json")
    public ResponseEntity<ApiData<MediaUploadUseCase.UploadedPart>> uploadProxyPart(
            @PathVariable UUID sessionId,
            @PathVariable int partNumber,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(value = "Content-Type", defaultValue = "application/octet-stream") String contentType,
            @RequestHeader(value = "Content-Length", required = false) Long contentLength,
            HttpServletRequest request
    ) throws IOException {
        if (contentLength == null) throw new BusinessException("分片上传必须携带 Content-Length");
        return ResponseEntity.ok(new ApiData<>(useCase.uploadProxyPart(
                sessionId, AuthenticatedPrincipals.requireUserId(user, "请先登录"), partNumber, contentType, contentLength, request.getInputStream())));
    }

    @PostMapping(value = "/{sessionId}/complete", produces = "application/json")
    public ResponseEntity<ApiData<MediaUploadUseCase.CompletionResult>> complete(
            @PathVariable UUID sessionId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return ResponseEntity.ok(new ApiData<>(useCase.complete(sessionId, AuthenticatedPrincipals.requireUserId(user, "请先登录"))));
    }

    @DeleteMapping(value = "/{sessionId}", produces = "application/json")
    public ResponseEntity<ApiData<MediaUploadUseCase.UploadSession>> abort(
            @PathVariable UUID sessionId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return ResponseEntity.ok(new ApiData<>(useCase.abort(sessionId, AuthenticatedPrincipals.requireUserId(user, "请先登录"))));
    }
}
