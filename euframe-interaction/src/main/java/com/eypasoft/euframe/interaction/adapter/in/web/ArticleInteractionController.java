package com.eypasoft.euframe.interaction.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.interaction.application.port.in.ArticleInteractionUseCase;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/interaction/articles")
@Validated
public class ArticleInteractionController {
    private final ArticleInteractionUseCase interactions;

    public ArticleInteractionController(ArticleInteractionUseCase interactions) {
        this.interactions = interactions;
    }

    @GetMapping("/{articleId}/status")
    public Result<ArticleInteractionUseCase.ArticleStatus> status(
            @PathVariable @Positive long articleId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return Result.success(interactions.getArticleStatus(articleId, userId(user)));
    }

    @PutMapping("/{articleId}/reactions/like")
    public Result<Boolean> like(
            @PathVariable @Positive long articleId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return Result.success(interactions.addArticleLike(articleId, requireUserId(user)));
    }

    @DeleteMapping("/{articleId}/reactions/like")
    public Result<Boolean> unlike(
            @PathVariable @Positive long articleId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return Result.success(interactions.removeArticleLike(articleId, requireUserId(user)));
    }

    @GetMapping("/{articleId}/comments")
    public Result<ArticleInteractionUseCase.CommentPage> comments(
            @PathVariable @Positive long articleId,
            @RequestParam(required = false) @Positive Long cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "latest") String sort,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        ArticleInteractionUseCase.CommentSort sortMode = "hot".equalsIgnoreCase(sort)
                ? ArticleInteractionUseCase.CommentSort.HOT
                : ArticleInteractionUseCase.CommentSort.LATEST;
        return Result.success(interactions.getComments(articleId, userId(user), cursor, size, sortMode));
    }

    @GetMapping("/{articleId}/comments/{rootId}/replies")
    public Result<ArticleInteractionUseCase.CommentPage> replies(
            @PathVariable @Positive long articleId, @PathVariable @Positive long rootId,
            @RequestParam(required = false) @Positive Long cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(interactions.getChildren(articleId, rootId, userId(user), cursor, size));
    }

    @GetMapping("/{articleId}/comments/{commentId}/thread")
    public Result<ArticleInteractionUseCase.CommentView> thread(
            @PathVariable @Positive long articleId, @PathVariable @Positive long commentId,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(interactions.getThreadContaining(articleId, commentId, userId(user)));
    }

    @PostMapping("/{articleId}/comments")
    public Result<ArticleInteractionUseCase.CommentView> createComment(
            @PathVariable @Positive long articleId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody CreateCommentRequest request
    ) {
        boolean bypassReview = hasModerationAuthority(SecurityContextHolder.getContext().getAuthentication());
        return Result.success(interactions.createComment(
                articleId, requireUserId(user),
                new ArticleInteractionUseCase.CreateComment(
                        request.content(), request.parentId(), request.replyToUserId(),
                        request.mentionUserIds(), bypassReview)
        ));
    }

    @PutMapping("/{articleId}/comments/{commentId}/reactions/like")
    public Result<Boolean> likeComment(
            @PathVariable @Positive long articleId,
            @PathVariable @Positive long commentId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return Result.success(interactions.addCommentLike(articleId, commentId, requireUserId(user)));
    }

    @DeleteMapping("/{articleId}/comments/{commentId}/reactions/like")
    public Result<Boolean> unlikeComment(
            @PathVariable @Positive long articleId,
            @PathVariable @Positive long commentId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return Result.success(interactions.removeCommentLike(articleId, commentId, requireUserId(user)));
    }

    private static Long userId(AuthenticatedUser user) {
        return user == null ? null : user.getId();
    }

    private static long requireUserId(AuthenticatedUser user) {
        Long id = userId(user);
        if (id == null || id <= 0) throw new BusinessException(401, "请先登录");
        return id;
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
}
