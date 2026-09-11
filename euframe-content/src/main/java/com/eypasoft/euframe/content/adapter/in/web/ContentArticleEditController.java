package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.port.in.UpdateContentArticleUseCase;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/content/articles")
public class ContentArticleEditController {

    private final UpdateContentArticleUseCase useCase;

    public ContentArticleEditController(UpdateContentArticleUseCase useCase) {
        this.useCase = useCase;
    }

    @PutMapping("/{articleId}")
    public ResponseEntity<Result<UpdateContentArticleUseCase.UpdatedArticle>> update(
            @PathVariable long articleId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody UpdateContentArticleRequest request
    ) {
        if (user == null || user.getId() == null) throw new BusinessException(401, "请先登录");
        return ResponseEntity.ok(Result.success(useCase.update(
                articleId, user.getId(), request.getExpectedVersion(), request.toCommand()
        )));
    }
}
