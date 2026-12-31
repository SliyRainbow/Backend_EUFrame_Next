package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.api.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.api.SearchContentUseCase;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.query.ContentSearchView;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;

@RestController
@RequestMapping("/api/v1/collections/users")
@Validated
public class UserCollectionArticlesController {
    private final SearchContentUseCase content;
    private final GetViewerContentRatingUseCase viewerRatings;

    public UserCollectionArticlesController(SearchContentUseCase content, GetViewerContentRatingUseCase viewerRatings) {
        this.content = content;
        this.viewerRatings = viewerRatings;
    }

    @GetMapping(value = "/{ownerId}/articles", produces = "application/json")
    public ApiData<PageResult<ContentSearchView.Item>> articles(
            @PathVariable @Positive long ownerId,
            @RequestParam(required = false) @Positive Long collectionId,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(required = false) @Size(max = 32) String type,
            @RequestParam(required = false) @Size(max = 100) String keyword,
            @AuthenticationPrincipal AuthenticatedAccount viewer
    ) {
        Long viewerId = viewer == null ? null : viewer.getId();
        return new ApiData<>(content.favorites(
                ownerId, viewerId, collectionId, parseType(type), keyword, page, size, viewerRatings.viewerRating(viewer)));
    }

    private static ArticleType parseType(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if ("ALL".equals(normalized)) return null;
        try {
            return ArticleType.valueOf(normalized);
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(400, "不支持的内容类型");
        }
    }
}
