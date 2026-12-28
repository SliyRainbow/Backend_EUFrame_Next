package com.eypasoft.euframe.engagement.collection.adapter.in.web;

import com.eypasoft.euframe.engagement.collection.application.port.in.DefaultCollectionUseCase;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.engagement.collection.domain.CollectionVisibility;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestBody;

@RestController
@RequestMapping("/api/v1/collections")
public class DefaultCollectionController {
    private final DefaultCollectionUseCase collections;

    public DefaultCollectionController(DefaultCollectionUseCase collections) {
        this.collections = collections;
    }

    @GetMapping(value = "/articles/{articleId}/status", produces = "application/json")
    public ApiData<DefaultCollectionUseCase.Status> status(
            @PathVariable long articleId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(collections.getStatus(articleId, AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录")));
    }

    @GetMapping(value = "/default/settings", produces = "application/json")
    public ApiData<DefaultCollectionUseCase.Settings> settings(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(collections.getSettings(AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录")));
    }

    @PutMapping(value = "/default/settings", produces = "application/json")
    public ApiData<DefaultCollectionUseCase.Settings> updateSettings(
            @Valid @RequestBody SettingsRequest request,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(collections.updateSettings(AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"), request.visibility()));
    }

    public record SettingsRequest(@NotNull CollectionVisibility visibility) { }

    @PutMapping(value = "/default/articles/{articleId}", produces = "application/json")
    public ApiData<Boolean> add(
            @PathVariable long articleId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(collections.add(articleId, AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录")));
    }

    @DeleteMapping(value = "/default/articles/{articleId}", produces = "application/json")
    public ApiData<Boolean> remove(
            @PathVariable long articleId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(collections.remove(articleId, AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录")));
    }
}
