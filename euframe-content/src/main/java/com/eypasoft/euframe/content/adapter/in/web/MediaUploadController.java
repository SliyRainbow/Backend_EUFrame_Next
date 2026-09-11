package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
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
@RequestMapping("/api/content/media-upload-sessions")
public class MediaUploadController {

    private final MediaUploadUseCase useCase;

    public MediaUploadController(MediaUploadUseCase useCase) {
        this.useCase = useCase;
    }

    @PostMapping
    public ResponseEntity<Result<MediaUploadUseCase.UploadSession>> createSession(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader("Idempotency-Key") UUID idempotencyKey,
            @Valid @RequestBody CreateMediaUploadSessionRequest request
    ) {
        MediaUploadUseCase.UploadSession session = useCase.createSession(
                requireActor(user), idempotencyKey, request.toCommand());
        Result<MediaUploadUseCase.UploadSession> body = Result.success(session);
        if (session.replayed()) return ResponseEntity.ok(body);
        return ResponseEntity.created(URI.create(
                "/api/content/media-upload-sessions/" + session.sessionId())).body(body);
    }

    @GetMapping("/{sessionId}")
    public ResponseEntity<Result<MediaUploadUseCase.UploadSession>> getSession(
            @PathVariable UUID sessionId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return ResponseEntity.ok(Result.success(useCase.getSession(sessionId, requireActor(user))));
    }

    @GetMapping("/{sessionId}/parts")
    public ResponseEntity<Result<List<MediaUploadUseCase.UploadedPart>>> listParts(
            @PathVariable UUID sessionId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return ResponseEntity.ok(Result.success(useCase.listParts(sessionId, requireActor(user))));
    }

    @PostMapping("/{sessionId}/parts/{partNumber}/authorization")
    public ResponseEntity<Result<MediaUploadUseCase.PartAuthorization>> authorizePart(
            @PathVariable UUID sessionId,
            @PathVariable int partNumber,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return ResponseEntity.ok(Result.success(
                useCase.authorizePart(sessionId, requireActor(user), partNumber)));
    }

    @PutMapping("/{sessionId}/parts/{partNumber}")
    public ResponseEntity<Result<MediaUploadUseCase.UploadedPart>> uploadProxyPart(
            @PathVariable UUID sessionId,
            @PathVariable int partNumber,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(value = "Content-Type", defaultValue = "application/octet-stream") String contentType,
            @RequestHeader(value = "Content-Length", required = false) Long contentLength,
            HttpServletRequest request
    ) throws IOException {
        if (contentLength == null) throw new BusinessException("分片上传必须携带 Content-Length");
        return ResponseEntity.ok(Result.success(useCase.uploadProxyPart(
                sessionId, requireActor(user), partNumber, contentType, contentLength, request.getInputStream())));
    }

    @PostMapping("/{sessionId}/complete")
    public ResponseEntity<Result<MediaUploadUseCase.CompletionResult>> complete(
            @PathVariable UUID sessionId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return ResponseEntity.ok(Result.success(useCase.complete(sessionId, requireActor(user))));
    }

    @DeleteMapping("/{sessionId}")
    public ResponseEntity<Result<MediaUploadUseCase.UploadSession>> abort(
            @PathVariable UUID sessionId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return ResponseEntity.ok(Result.success(useCase.abort(sessionId, requireActor(user))));
    }

    private static long requireActor(AuthenticatedUser user) {
        if (user == null || user.getId() == null) throw new BusinessException(401, "请先登录");
        return user.getId();
    }
}
