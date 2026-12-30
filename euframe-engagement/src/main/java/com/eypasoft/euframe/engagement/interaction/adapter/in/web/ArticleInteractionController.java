package com.eypasoft.euframe.engagement.interaction.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.engagement.interaction.application.port.in.ArticleInteractionUseCase;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/interaction/articles")
@Validated
public class ArticleInteractionController {
    private final ArticleInteractionUseCase interactions;

    public ArticleInteractionController(ArticleInteractionUseCase interactions) {
        this.interactions = interactions;
    }

    @GetMapping(value = "/{articleId}/status", produces = "application/json")
    public ApiData<ArticleInteractionUseCase.ArticleStatus> status(
            @PathVariable @Positive long articleId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(interactions.getArticleStatus(articleId, userId(user)));
    }

    @PutMapping(value = "/{articleId}/reactions/like", produces = "application/json")
    public ApiData<Boolean> like(
            @PathVariable @Positive long articleId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(interactions.addArticleLike(articleId, AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录")));
    }

    @DeleteMapping(value = "/{articleId}/reactions/like", produces = "application/json")
    public ApiData<Boolean> unlike(
            @PathVariable @Positive long articleId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(interactions.removeArticleLike(articleId, AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录")));
    }

    @GetMapping(value = "/{articleId}/comments", produces = "application/json")
    public ApiData<ArticleInteractionUseCase.CommentPage> comments(
            @PathVariable @Positive long articleId,
            @RequestParam(required = false) @Positive Long cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "latest") String sort,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        ArticleInteractionUseCase.CommentSort sortMode = "hot".equalsIgnoreCase(sort)
                ? ArticleInteractionUseCase.CommentSort.HOT
                : ArticleInteractionUseCase.CommentSort.LATEST;
        return new ApiData<>(interactions.getComments(articleId, userId(user), cursor, size, sortMode));
    }

    @GetMapping(value = "/{articleId}/comments/{rootId}/replies", produces = "application/json")
    public ApiData<ArticleInteractionUseCase.CommentPage> replies(
            @PathVariable @Positive long articleId, @PathVariable @Positive long rootId,
            @RequestParam(required = false) @Positive Long cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(interactions.getChildren(articleId, rootId, userId(user), cursor, size));
    }

    @GetMapping(value = "/{articleId}/comments/{commentId}/thread", produces = "application/json")
    public ApiData<ArticleInteractionUseCase.CommentView> thread(
            @PathVariable @Positive long articleId, @PathVariable @Positive long commentId,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(interactions.getThreadContaining(articleId, commentId, userId(user)));
    }

    @PostMapping(value = "/{articleId}/comments", produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiData<ArticleInteractionUseCase.CommentView> createComment(
            @PathVariable @Positive long articleId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody CreateCommentRequest request
    ) {
        boolean bypassReview = hasModerationAuthority(SecurityContextHolder.getContext().getAuthentication());
        return new ApiData<>(interactions.createComment(
                articleId, AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"),
                new ArticleInteractionUseCase.CreateComment(
                        request.content(), request.parentId(), request.replyToUserId(),
                        request.mentionUserIds(), bypassReview)
        ));
    }

    @PatchMapping(value = "/{articleId}/comments/{commentId}", produces = "application/json")
    public ApiData<ArticleInteractionUseCase.CommentView> editComment(
            @PathVariable @Positive long articleId,
            @PathVariable @Positive long commentId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody EditCommentRequest request
    ) {
        return new ApiData<>(interactions.editOwnComment(
                articleId, commentId, AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"),
                request.content()
        ));
    }

    @DeleteMapping(value = "/{articleId}/comments/{commentId}", produces = "application/json")
    public ApiData<java.util.Map<String, Integer>> deleteComment(
            @PathVariable @Positive long articleId,
            @PathVariable @Positive long commentId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(java.util.Map.of(
                "deleted", interactions.deleteOwnComment(articleId, commentId, AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"))
        ));
    }

    @PutMapping(value = "/{articleId}/comments/{commentId}/pin", produces = "application/json")
    public ApiData<ArticleInteractionUseCase.CommentView> pinComment(
            @PathVariable @Positive long articleId,
            @PathVariable @Positive long commentId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(interactions.pinComment(
                articleId, commentId, AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录")
        ));
    }

    @DeleteMapping(value = "/{articleId}/comments/{commentId}/pin", produces = "application/json")
    public ApiData<ArticleInteractionUseCase.CommentView> unpinComment(
            @PathVariable @Positive long articleId,
            @PathVariable @Positive long commentId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(interactions.unpinComment(
                articleId, commentId, AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录")
        ));
    }

    @PutMapping(value = "/{articleId}/comments/{commentId}/reactions/like", produces = "application/json")
    public ApiData<Boolean> likeComment(
            @PathVariable @Positive long articleId,
            @PathVariable @Positive long commentId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(interactions.addCommentLike(articleId, commentId, AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录")));
    }

    @DeleteMapping(value = "/{articleId}/comments/{commentId}/reactions/like", produces = "application/json")
    public ApiData<Boolean> unlikeComment(
            @PathVariable @Positive long articleId,
            @PathVariable @Positive long commentId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(interactions.removeCommentLike(articleId, commentId, AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录")));
    }

    private static Long userId(AuthenticatedUser user) {
        return user == null ? null : user.getId();
    }

    private static boolean hasModerationAuthority(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) return false;
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            String name = authority.getAuthority();
            if ("ROLE_ADMIN".equals(name) || "ROLE_EDITOR".equals(name)) {
                return true;
            }
        }
        return false;
    }

    public record CreateCommentRequest(
            /** 富文本正文（与论坛回复同形态）；服务端净化后按纯文本投影再校验一次长度 */
            @NotBlank @Size(max = 20000) String content,
            Long parentId,
            Long replyToUserId,
            /** 正文里 "@昵称" 对应的用户 id；服务端会去重、剔除自己并校验存在性。 */
            @Size(max = 10) List<Long> mentionUserIds
    ) { }

    public record EditCommentRequest(
            /** 富文本正文；服务端净化并校验纯文本长度 */
            @NotBlank @Size(max = 20000) String content
    ) { }
}
