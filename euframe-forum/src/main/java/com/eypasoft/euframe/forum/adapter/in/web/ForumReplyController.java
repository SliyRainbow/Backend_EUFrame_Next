package com.eypasoft.euframe.forum.adapter.in.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PutMapping;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.forum.application.port.in.ForumReplyUseCase;
import com.eypasoft.euframe.forum.application.port.in.ForumReplyUseCase.ReplyPage;
import com.eypasoft.euframe.forum.application.port.in.ForumReplyUseCase.ReplyView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import java.net.URI;
import java.util.Locale;

@RestController
@RequestMapping("/api/v1/forum/topics/{topicId}/replies")
public class ForumReplyController {
    private final ForumReplyUseCase replies;

    public ForumReplyController(ForumReplyUseCase replies) {
        this.replies = replies;
    }

    @GetMapping(produces = "application/json")
    public ApiData<ReplyPage> listReplies(
            @PathVariable long topicId,
            @RequestParam(required = false) Long cursor,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "asc") String sort,
            @RequestParam(defaultValue = "false") boolean authorOnly,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        ForumReplyUseCase.ReplySort sortMode = switch (sort.toLowerCase(Locale.ROOT)) {
            case "desc" -> ForumReplyUseCase.ReplySort.NEWEST;
            case "hot" -> ForumReplyUseCase.ReplySort.HOT;
            default -> ForumReplyUseCase.ReplySort.OLDEST;
        };
        Long viewerId = user == null ? null : user.getId();
        return new ApiData<>(replies.listReplies(topicId, cursor, size, sortMode, authorOnly, viewerId));
    }

    /** 展开某个主楼下的更多楼中楼。 */
    @GetMapping(value = "/{replyId}/children", produces = "application/json")
    public ApiData<ForumReplyUseCase.ChildPage> listChildren(
            @PathVariable long topicId,
            @PathVariable long replyId,
            @RequestParam(required = false) Long cursor,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        Long viewerId = user == null ? null : user.getId();
        return new ApiData<>(replies.listChildren(topicId, replyId, cursor, size, viewerId));
    }

    @PutMapping(value = "/{replyId}/reactions/like", produces = "application/json")
    public ApiData<ForumReplyUseCase.ReactionStatus> likeReply(
            @PathVariable long topicId,
            @PathVariable long replyId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(replies.setReplyReaction(topicId, replyId,
                AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"), true));
    }

    @DeleteMapping(value = "/{replyId}/reactions/like", produces = "application/json")
    public ApiData<ForumReplyUseCase.ReactionStatus> unlikeReply(
            @PathVariable long topicId,
            @PathVariable long replyId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(replies.setReplyReaction(topicId, replyId,
                AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"), false));
    }

    @PostMapping(produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiData<ReplyView>> createReply(
            @PathVariable long topicId,
            @Valid @RequestBody CreateReplyRequest request,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        long authorId = AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录");
        var reply = replies.createReply(topicId, authorId,
                new ForumReplyUseCase.CreateReply(request.content(), request.parentReplyId(), request.replyToUserId()));
        return ResponseEntity.created(URI.create("/api/v1/forum/topics/" + topicId + "/replies/" + reply.id()))
                .body(new ApiData<>(reply));
    }

    @PatchMapping(value = "/{replyId}", produces = "application/json")
    public ApiData<ReplyView> editReply(
            @PathVariable long topicId,
            @PathVariable long replyId,
            @Valid @RequestBody EditReplyRequest request,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(replies.editOwnReply(
                topicId, replyId, AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"),
                request.content()
        ));
    }

    @DeleteMapping(value = "/{replyId}", produces = "application/json")
    public ApiData<Boolean> deleteReply(
            @PathVariable long topicId,
            @PathVariable long replyId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        replies.deleteOwnReply(topicId, replyId, AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"));
        return new ApiData<>(true);
    }

    record CreateReplyRequest(
            @NotBlank @Size(max = 40_000) String content,
            @Positive Long parentReplyId,
            @Positive Long replyToUserId
    ) { }

    record EditReplyRequest(
            @NotBlank @Size(max = 40_000) String content
    ) { }

}
