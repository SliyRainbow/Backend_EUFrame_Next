package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.content.api.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.application.port.in.LiteratureReadingProgressUseCase;
import com.eypasoft.euframe.content.application.query.LiteratureReadingProgressView;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 登录用户的文学作品阅读进度接口：按作品读取与同步当前章节及滚动比例。
 */
@RestController
@RequestMapping("/api/v1/content/articles/{articleId}/reading/progress")
@Validated
public class LiteratureReadingProgressController {

    private final LiteratureReadingProgressUseCase progress;
    private final GetViewerContentRatingUseCase viewerRatings;

    public LiteratureReadingProgressController(
            LiteratureReadingProgressUseCase progress,
            GetViewerContentRatingUseCase viewerRatings
    ) {
        this.progress = progress;
        this.viewerRatings = viewerRatings;
    }

    @GetMapping(produces = "application/json")
    public ResponseEntity<ApiData<LiteratureReadingProgressView>> get(
            @PathVariable long articleId,
            @AuthenticationPrincipal AuthenticatedAccount user
    ) {
        long userId = AuthenticatedPrincipals.requireUserId(user, "请先登录");
        LiteratureReadingProgressView view = progress.find(articleId, userId, viewerRatings.viewerRating(user))
                .orElse(null);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new ApiData<>(view));
    }

    @PutMapping(produces = "application/json")
    public ResponseEntity<ApiData<LiteratureReadingProgressView>> upsert(
            @PathVariable long articleId,
            @AuthenticationPrincipal AuthenticatedAccount user,
            @Valid @RequestBody UpsertLiteratureReadingProgressRequest request
    ) {
        long userId = AuthenticatedPrincipals.requireUserId(user, "请先登录");
        LiteratureReadingProgressView saved = progress.upsert(
                articleId,
                userId,
                viewerRatings.viewerRating(user),
                request.chapterId(),
                request.scrollRatio(),
                request.updatedAt()
        );
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new ApiData<>(saved));
    }
}
