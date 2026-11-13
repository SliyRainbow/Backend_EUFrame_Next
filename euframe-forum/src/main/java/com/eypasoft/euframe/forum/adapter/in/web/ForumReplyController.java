package com.eypasoft.euframe.forum.adapter.in.web;

import com.eypasoft.euframe.common.response.Result;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.util.Locale;

@RestController
@RequestMapping("/api/forum/topics/{topicId}/replies")
public class ForumReplyController {
    private final ForumReplyUseCase replies;

    public ForumReplyController(ForumReplyUseCase replies) {
        this.replies = replies;
    }

    @GetMapping
    public Result<ReplyPage> listReplies(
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
        return Result.success(replies.listReplies(topicId, cursor, size, sortMode, authorOnly, viewerId));
    }

    /** 展开某个主楼下的更多楼中楼。 */
    @GetMapping("/{replyId}/children")
    public Result<ForumReplyUseCase.ChildPage> listChildren(
            @PathVariable long topicId,
            @PathVariable long replyId,
            @RequestParam(required = false) Long cursor,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        Long viewerId = user == null ? null : user.getId();
        return Result.success(replies.listChildren(topicId, replyId, cursor, size, viewerId));
    }

    @PostMapping("/{replyId}/reaction")
    public Result<ForumReplyUseCase.ReactionStatus> toggleReplyReaction(
            @PathVariable long topicId,
            @PathVariable long replyId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return Result.success(replies.toggleReplyReaction(topicId, replyId,
                ForumTopicController.requireUserId(user)));
    }

    @PostMapping
    public Result<ReplyView> createReply(
            @PathVariable long topicId,
            @Valid @RequestBody CreateReplyRequest request,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        long authorId = ForumTopicController.requireUserId(user);
        return Result.success(replies.createReply(topicId, authorId,
                new ForumReplyUseCase.CreateReply(request.content(), request.parentReplyId(), request.replyToUserId())));
    }

    @DeleteMapping("/{replyId}")
    public Result<Boolean> deleteReply(
            @PathVariable long topicId,
            @PathVariable long replyId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        replies.deleteOwnReply(topicId, replyId, ForumTopicController.requireUserId(user));
        return Result.success(true);
    }

    record CreateReplyRequest(
            @NotBlank @Size(max = 40_000) String content,
            @Positive Long parentReplyId,
            @Positive Long replyToUserId
    ) { }

}
