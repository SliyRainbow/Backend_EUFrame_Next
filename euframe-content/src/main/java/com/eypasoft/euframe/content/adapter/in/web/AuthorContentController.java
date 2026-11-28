package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.application.port.in.SearchContentUseCase;
import com.eypasoft.euframe.content.application.query.ContentSearchView;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/content/authors")
@Validated
public class AuthorContentController {
    private final SearchContentUseCase content;
    private final GetViewerContentRatingUseCase viewerRatings;

    public AuthorContentController(SearchContentUseCase content, GetViewerContentRatingUseCase viewerRatings) {
        this.content = content;
        this.viewerRatings = viewerRatings;
    }

    @GetMapping(value = "/me/articles", produces = "application/json")
    public ApiData<PageResult<ContentSearchView.Item>> myArticles(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(required = false) ArticleType type,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        if (user == null || user.getId() == null) {
            throw new com.eypasoft.euframe.common.exception.BusinessException(401, "请先登录");
        }
        return new ApiData<>(content.ownedBy(user.getId(), type, page, size));
    }

    @GetMapping(value = "/{authorId}/articles", produces = "application/json")
    public ApiData<PageResult<ContentSearchView.Item>> articles(
            @PathVariable @Positive long authorId,
            @RequestParam(required = false) ArticleType type,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @AuthenticationPrincipal AuthenticatedAccount viewer
    ) {
        return new ApiData<>(content.byAuthor(authorId, type, page, size, viewerRatings.viewerRating(viewer)));
    }
}
