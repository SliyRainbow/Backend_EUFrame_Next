package com.eypasoft.euframe.engagement.collection.adapter.in.web;

import com.eypasoft.euframe.engagement.collection.application.port.in.DefaultCollectionUseCase;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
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
        return new ApiData<>(collections.getStatus(articleId, requireUserId(user)));
    }

    @GetMapping(value = "/default/settings", produces = "application/json")
    public ApiData<DefaultCollectionUseCase.Settings> settings(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(collections.getSettings(requireUserId(user)));
    }

    @PutMapping(value = "/default/settings", produces = "application/json")
    public ApiData<DefaultCollectionUseCase.Settings> updateSettings(
            @Valid @RequestBody SettingsRequest request,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(collections.updateSettings(requireUserId(user), request.visibility()));
    }

    public record SettingsRequest(@NotNull CollectionVisibility visibility) { }

    @PutMapping(value = "/default/articles/{articleId}", produces = "application/json")
    public ApiData<Boolean> add(
            @PathVariable long articleId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(collections.add(articleId, requireUserId(user)));
    }

    @DeleteMapping(value = "/default/articles/{articleId}", produces = "application/json")
    public ApiData<Boolean> remove(
            @PathVariable long articleId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(collections.remove(articleId, requireUserId(user)));
    }

    private static long requireUserId(AuthenticatedUser user) {
        if (user == null || user.getId() == null || user.getId() <= 0) {
            throw new BusinessException(401, "请先登录");
        }
        return user.getId();
    }
}
