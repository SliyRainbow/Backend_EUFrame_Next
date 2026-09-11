package com.eypasoft.euframe.forum.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase;
import com.eypasoft.euframe.forum.application.port.in.ModerateBoardUseCase;
import com.eypasoft.euframe.forum.application.port.in.ModerateBoardUseCase.ModeratorMember;
import com.eypasoft.euframe.forum.application.port.in.ModerateBoardUseCase.ModeratorScope;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;

/**
 * 版主在前台行使治理权的入口。
 *
 * 不能挂在 /api/admin/** 下：那一段被 SecurityConfig 限成 EDITOR，版主进不来。
 * 这里对任意登录用户开放，具体能不能动某个帖子由应用层按「该帖所属版块的版主」判定。
 */
@RestController
@RequestMapping("/api/forum/moderation")
@Validated
public class ForumModerationController {

    private final ModerateBoardUseCase moderation;

    public ForumModerationController(ModerateBoardUseCase moderation) {
        this.moderation = moderation;
    }

    /** 前端据此决定是否渲染治理入口；游客拿到 siteWide=false + 空版块列表。 */
    @GetMapping("/scope")
    public Result<ModeratorScope> myScope(
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        long actorId = user == null || user.getId() == null ? 0L : user.getId();
        return Result.success(moderation.myScope(actorId, isSiteWide(authentication)));
    }

    /** 我管的版块里待审的帖子（先到先审）；列表流只查 PUBLISHED，版主没有这个入口就看不到待审帖。 */
    @GetMapping("/queue")
    public Result<ForumTopicUseCase.TopicPage> pendingQueue(
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") @Positive int size,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        return Result.success(moderation.pendingQueue(
                requireUserId(user), isSiteWide(authentication), cursor, size));
    }

    /** 版块版主名单，公开可见（版块页展示"版主：xxx"）。 */
    @GetMapping("/boards/{slug}/moderators")
    public Result<List<ModeratorMember>> boardModerators(@PathVariable @NotBlank @Size(max = 64) String slug) {
        return Result.success(moderation.listBoardModerators(slug));
    }

    /** 申请当版主（老站侧栏那个"申请"按钮）。 */
    @PostMapping("/boards/{slug}/apply")
    public Result<String> applyForModerator(
            @PathVariable @NotBlank @Size(max = 64) String slug,
            @Valid @RequestBody ReasonRequest request,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        boolean submitted = moderation.applyForModerator(slug, requireUserId(user), request.reason());
        return Result.success(submitted ? "申请已提交，等待管理员处理" : "你已经提交过申请了，请耐心等待");
    }

    @PostMapping("/topics/{topicId}/review")
    public Result<String> review(
            @PathVariable @Positive long topicId,
            @Valid @RequestBody ReviewRequest request,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        moderation.reviewTopic(topicId, request.approve(), request.reason(),
                requireUserId(user), isSiteWide(authentication));
        return Result.success(request.approve() ? "已通过" : "已驳回");
    }

    @PostMapping("/topics/{topicId}/pin")
    public Result<String> pin(
            @PathVariable @Positive long topicId,
            @Valid @RequestBody FlagRequest request,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        moderation.pinTopicInBoard(topicId, request.value(), requireUserId(user), isSiteWide(authentication));
        return Result.success(request.value() ? "已在版内置顶" : "已取消置顶");
    }

    @PostMapping("/topics/{topicId}/feature")
    public Result<String> feature(
            @PathVariable @Positive long topicId,
            @Valid @RequestBody FlagRequest request,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        moderation.featureTopic(topicId, request.value(), requireUserId(user), isSiteWide(authentication));
        return Result.success(request.value() ? "已设为精华" : "已取消精华");
    }

    @PostMapping("/topics/{topicId}/lock")
    public Result<String> lock(
            @PathVariable @Positive long topicId,
            @Valid @RequestBody FlagRequest request,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        moderation.lockTopic(topicId, request.value(), requireUserId(user), isSiteWide(authentication));
        return Result.success(request.value() ? "已锁定" : "已解锁");
    }

    @PostMapping("/topics/{topicId}/hide")
    public Result<String> hide(
            @PathVariable @Positive long topicId,
            @Valid @RequestBody ReasonRequest request,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        moderation.hideTopic(topicId, request.reason(), requireUserId(user), isSiteWide(authentication));
        return Result.success("已隐藏");
    }

    @PostMapping("/topics/{topicId}/restore")
    public Result<String> restore(
            @PathVariable @Positive long topicId,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        moderation.restoreTopic(topicId, requireUserId(user), isSiteWide(authentication));
        return Result.success("已恢复");
    }

    @PostMapping("/topics/{topicId}/delete")
    public Result<String> deleteTopic(
            @PathVariable @Positive long topicId,
            @Valid @RequestBody ReasonRequest request,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        moderation.deleteTopic(topicId, request.reason(), requireUserId(user), isSiteWide(authentication));
        return Result.success("已删除");
    }

    /** 精彩回复标记（老站的"设为精彩"）。 */
    @PostMapping("/replies/{replyId}/highlight")
    public Result<String> highlight(
            @PathVariable @Positive long replyId,
            @Valid @RequestBody FlagRequest request,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        moderation.highlightReply(replyId, request.value(), requireUserId(user), isSiteWide(authentication));
        return Result.success(request.value() ? "已设为精彩回复" : "已取消精彩");
    }

    /** 移动帖子到别的版块：源版块与目标版块都要有权限。 */
    @PostMapping("/topics/{topicId}/move")
    public Result<String> move(
            @PathVariable @Positive long topicId,
            @Valid @RequestBody MoveRequest request,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        moderation.moveTopic(topicId, request.board(), requireUserId(user), isSiteWide(authentication));
        return Result.success("已移动到新版块");
    }

    /** 代替楼主采纳答案。 */
    @PostMapping("/topics/{topicId}/accept/{replyId}")
    public Result<String> accept(
            @PathVariable @Positive long topicId,
            @PathVariable @Positive long replyId,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        moderation.acceptAnswer(topicId, replyId, requireUserId(user), isSiteWide(authentication));
        return Result.success("已采纳该回答");
    }

    @PostMapping("/replies/{replyId}/delete")
    public Result<String> deleteReply(
            @PathVariable @Positive long replyId,
            @Valid @RequestBody ReasonRequest request,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        moderation.deleteReply(replyId, request.reason(), requireUserId(user), isSiteWide(authentication));
        return Result.success("已删除");
    }

    private static long requireUserId(AuthenticatedUser user) {
        if (user == null || user.getId() == null || user.getId() <= 0) {
            throw new BusinessException(401, "请先登录");
        }
        return user.getId();
    }

    /** 全站管理身份不受版块限制；与 ForumTopicController 的角色判定保持一致。 */
    private static boolean isSiteWide(Authentication authentication) {
        if (authentication == null) return false;
        Set<String> wanted = Set.of("ROLE_ADMIN", "ROLE_EDITOR");
        return authentication.getAuthorities().stream()
                .anyMatch(authority -> wanted.contains(authority.getAuthority()));
    }

    record ReviewRequest(boolean approve, @Size(max = 500) String reason) { }
    record FlagRequest(boolean value) { }
    record ReasonRequest(@Size(max = 500) String reason) { }
    record MoveRequest(@NotBlank @Size(max = 64) String board) { }
}
