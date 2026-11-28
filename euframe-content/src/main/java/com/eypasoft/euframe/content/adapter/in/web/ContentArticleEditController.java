package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.port.in.DeleteContentArticleUseCase;
import com.eypasoft.euframe.content.application.port.in.UpdateContentArticleUseCase;
import jakarta.validation.Valid;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 作者编辑、删除自己的作品。每个写操作都带上编辑器看到的版本号，别处先改过就报冲突。 */
@RestController
@RequestMapping("/api/v1/content/articles")
@Validated
public class ContentArticleEditController {

    private final UpdateContentArticleUseCase useCase;
    private final DeleteContentArticleUseCase deletion;

    public ContentArticleEditController(UpdateContentArticleUseCase useCase, DeleteContentArticleUseCase deletion) {
        this.useCase = useCase;
        this.deletion = deletion;
    }

    @PutMapping(value = "/{articleId}", produces = "application/json")
    public ResponseEntity<ApiData<UpdateContentArticleUseCase.UpdatedArticle>> update(
            @PathVariable long articleId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody UpdateContentArticleRequest request
    ) {
        return ResponseEntity.ok(new ApiData<>(useCase.update(
                articleId, requireUser(user), request.getExpectedVersion(), request.toCommand()
        )));
    }

    /** 放弃已发布作品的修订稿，返回作品的新版本 */
    @DeleteMapping(value = "/{articleId}/revision", produces = "application/json")
    public ApiData<Long> discardRevision(
            @PathVariable long articleId,
            @RequestParam @PositiveOrZero long expectedVersion,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(useCase.discardRevision(articleId, requireUser(user), expectedVersion));
    }

    @DeleteMapping("/{articleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @PathVariable long articleId,
            @RequestParam @PositiveOrZero long expectedVersion,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        deletion.delete(articleId, requireUser(user), expectedVersion);
    }

    private static long requireUser(AuthenticatedUser user) {
        if (user == null || user.getId() == null) throw new BusinessException(401, "请先登录");
        return user.getId();
    }
}
