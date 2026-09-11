package com.eypasoft.euframe.collection.adapter.in.web;

import com.eypasoft.euframe.collection.application.port.in.DefaultCollectionUseCase;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/collections")
public class DefaultCollectionController {
    private final DefaultCollectionUseCase collections;

    public DefaultCollectionController(DefaultCollectionUseCase collections) {
        this.collections = collections;
    }

    @GetMapping("/articles/{articleId}/status")
    public Result<DefaultCollectionUseCase.Status> status(
            @PathVariable long articleId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return Result.success(collections.getStatus(articleId, requireUserId(user)));
    }

    @PutMapping("/default/articles/{articleId}")
    public Result<Boolean> add(
            @PathVariable long articleId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return Result.success(collections.add(articleId, requireUserId(user)));
    }

    @DeleteMapping("/default/articles/{articleId}")
    public Result<Boolean> remove(
            @PathVariable long articleId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return Result.success(collections.remove(articleId, requireUserId(user)));
    }

    private static long requireUserId(AuthenticatedUser user) {
        if (user == null || user.getId() == null || user.getId() <= 0) {
            throw new BusinessException(401, "请先登录");
        }
        return user.getId();
    }
}
