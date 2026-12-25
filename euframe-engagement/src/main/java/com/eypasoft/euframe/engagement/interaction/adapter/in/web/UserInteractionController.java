package com.eypasoft.euframe.engagement.interaction.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.engagement.interaction.application.port.in.ArticleInteractionUseCase;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import com.eypasoft.euframe.common.security.AuthenticatedUser;

@RestController
@RequestMapping("/api/v1/interaction/users")
@Validated
public class UserInteractionController {
    private final ArticleInteractionUseCase interactions;

    public UserInteractionController(ArticleInteractionUseCase interactions) {
        this.interactions = interactions;
    }

    @GetMapping(value = "/{userId}/comments", produces = "application/json")
    public ApiData<ArticleInteractionUseCase.UserCommentPage> comments(
            @PathVariable @Positive long userId,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @AuthenticationPrincipal AuthenticatedUser viewer
    ) {
        return new ApiData<>(interactions.getUserComments(userId, viewer == null ? null : viewer.getId(), page, size));
    }
}
