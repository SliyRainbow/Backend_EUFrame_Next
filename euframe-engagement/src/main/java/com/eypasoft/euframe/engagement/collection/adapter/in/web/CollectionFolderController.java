package com.eypasoft.euframe.engagement.collection.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.engagement.collection.application.port.in.CollectionFolderUseCase;
import com.eypasoft.euframe.engagement.collection.domain.CollectionFolder;
import com.eypasoft.euframe.engagement.collection.domain.CollectionVisibility;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/collections")
@Validated
public class CollectionFolderController {
    private final CollectionFolderUseCase folders;

    public CollectionFolderController(CollectionFolderUseCase folders) {
        this.folders = folders;
    }

    @GetMapping(produces = "application/json")
    public ApiData<List<CollectionFolder>> listMine(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(folders.listMine(AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录")));
    }

    @PostMapping(produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiData<CollectionFolder> create(
            @Valid @RequestBody CreateFolderRequest request,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(folders.create(
                AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"),
                request.name(),
                request.description(),
                request.visibility()
        ));
    }

    @PatchMapping(value = "/{collectionId}", produces = "application/json")
    public ApiData<CollectionFolder> update(
            @PathVariable @Positive long collectionId,
            @Valid @RequestBody UpdateFolderRequest request,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(folders.update(
                AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"),
                collectionId,
                request.name(),
                request.description(),
                request.visibility()
        ));
    }

    @DeleteMapping(value = "/{collectionId}", produces = "application/json")
    public ApiData<Boolean> delete(
            @PathVariable @Positive long collectionId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(folders.delete(
                AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"),
                collectionId
        ));
    }

    @PutMapping(value = "/{collectionId}/articles/{articleId}", produces = "application/json")
    public ApiData<Boolean> addArticle(
            @PathVariable @Positive long collectionId,
            @PathVariable @Positive long articleId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(folders.addArticle(
                AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"),
                collectionId,
                articleId
        ));
    }

    @DeleteMapping(value = "/{collectionId}/articles/{articleId}", produces = "application/json")
    public ApiData<Boolean> removeArticle(
            @PathVariable @Positive long collectionId,
            @PathVariable @Positive long articleId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(folders.removeArticle(
                AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"),
                collectionId,
                articleId
        ));
    }

    @GetMapping(value = "/articles/{articleId}", produces = "application/json")
    public ApiData<CollectionFolderUseCase.ArticleMembership> membership(
            @PathVariable @Positive long articleId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(folders.getArticleMembership(
                AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"),
                articleId
        ));
    }

    public record CreateFolderRequest(
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String description,
            CollectionVisibility visibility
    ) { }

    public record UpdateFolderRequest(
            @Size(max = 100) String name,
            @Size(max = 500) String description,
            CollectionVisibility visibility
    ) { }
}
