package com.eypasoft.euframe.forum.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.ReactionStatus;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.TopicFilter;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.TopicDetail;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.TopicPage;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.TopicSort;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.TopicType;
import com.eypasoft.euframe.forum.application.port.in.ScoreTopicUseCase;
import com.eypasoft.euframe.forum.application.port.in.ScoreTopicUseCase.ScoreState;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/forum/topics")
public class ForumTopicController {
    private final ForumTopicUseCase topics;
    private final ScoreTopicUseCase scores;

    public ForumTopicController(ForumTopicUseCase topics, ScoreTopicUseCase scores) {
        this.topics = topics;
        this.scores = scores;
    }

    @GetMapping
    public Result<TopicPage> listTopics(
            @RequestParam(required = false) String board,
            @RequestParam(defaultValue = "latest-reply") String sort,
            @RequestParam(required = false) String filter,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        // filter=following 需要 viewer；游客走到这里会拿到空列表而不是全站流
        return Result.success(topics.listTopics(board, parseSort(sort), parseFilter(filter),
                toViewer(user, authentication), cursor, size));
    }

    /** 我的帖子（含草稿/待审/被驳回），status 可选过滤。字面量路径须先于 /{topicId} 声明习惯放前面。 */
    @GetMapping("/mine")
    public Result<TopicPage> listMine(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return Result.success(topics.listMine(requireUserId(user), status, cursor, size));
    }

    /** 我收藏的帖子，按收藏时间倒序。 */
    @GetMapping("/favorites")
    public Result<TopicPage> listFavorites(
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return Result.success(topics.listFavorites(requireUserId(user), cursor, size));
    }

    @GetMapping("/{topicId}")
    public Result<TopicDetail> getTopic(
            @PathVariable long topicId,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication,
            HttpServletRequest request
    ) {
        return Result.success(topics.getTopic(topicId, toViewer(user, authentication), viewKey(user, request)));
    }

    @GetMapping("/{topicId}/related")
    public Result<List<ForumTopicUseCase.TopicSummary>> listRelated(
            @PathVariable long topicId,
            @RequestParam(defaultValue = "5") int size
    ) {
        return Result.success(topics.listRelated(topicId, size));
    }

    @PostMapping
    public Result<TopicDetail> createTopic(
            @Valid @RequestBody CreateTopicRequest request,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        return Result.success(topics.createTopic(requireUserId(user),
                new ForumTopicUseCase.CreateTopic(
                        request.board(), request.title(), request.content(),
                        parseType(request.type()), request.coverImage(), request.topic(), request.tags(),
                        request.viewAccess(), toPollSpec(request.poll()), request.draft()),
                canBypassReview(authentication), hasAnyRole(authentication, "ROLE_VIP")));
    }

    @PutMapping("/{topicId}")
    public Result<TopicDetail> updateTopic(
            @PathVariable long topicId,
            @Valid @RequestBody UpdateTopicRequest request,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        return Result.success(topics.updateTopic(requireUserId(user), topicId,
                new ForumTopicUseCase.UpdateTopic(
                        request.board(), request.title(), request.content(),
                        request.type() == null ? null : parseType(request.type()),
                        request.coverImage(), request.topic(), request.tags(),
                        request.viewAccess(), toPollSpec(request.poll())),
                canBypassReview(authentication)));
    }

    @PostMapping("/{topicId}/publish")
    public Result<TopicDetail> publishTopic(
            @PathVariable long topicId,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        return Result.success(topics.publishTopic(requireUserId(user), topicId, canBypassReview(authentication)));
    }

    @DeleteMapping("/{topicId}")
    public Result<Boolean> deleteTopic(
            @PathVariable long topicId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        topics.deleteOwnTopic(requireUserId(user), topicId);
        return Result.success(true);
    }

    @PostMapping("/{topicId}/poll/votes")
    public Result<ForumTopicUseCase.PollView> votePoll(
            @PathVariable long topicId,
            @Valid @RequestBody VotePollRequest request,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return Result.success(topics.votePoll(topicId, requireUserId(user), request.optionIds()));
    }

    /** 帖子评分：delta 只接受 +1 / -1，每人对同一帖累计 ±5。 */
    @PostMapping("/{topicId}/score")
    public Result<ScoreState> rate(
            @PathVariable long topicId,
            @Valid @RequestBody ScoreRequest request,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return Result.success(scores.rate(topicId, requireUserId(user), request.delta()));
    }

    @PostMapping("/{topicId}/favorite")
    public Result<ReactionStatus> toggleFavorite(
            @PathVariable long topicId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return Result.success(topics.toggleFavorite(topicId, requireUserId(user)));
    }

    @PostMapping("/{topicId}/accept/{replyId}")
    public Result<Boolean> acceptReply(
            @PathVariable long topicId,
            @PathVariable long replyId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        topics.acceptReply(topicId, replyId, requireUserId(user));
        return Result.success(true);
    }

    record CreateTopicRequest(
            @NotBlank String board,
            @NotBlank @Size(max = 120) String title,
            @NotBlank @Size(max = 200_000) String content,
            String type,
            @Size(max = 512) String coverImage,
            @Size(max = 24) String topic,
            @Size(max = 10) List<@Size(max = 24) String> tags,
            @Size(max = 16) String viewAccess,
            PollRequest poll,
            boolean draft
    ) { }

    /** 编辑是补丁语义：null 字段不变；话题/标签整体重设。 */
    record UpdateTopicRequest(
            String board,
            @Size(max = 120) String title,
            @Size(max = 200_000) String content,
            String type,
            @Size(max = 512) String coverImage,
            @Size(max = 24) String topic,
            @Size(max = 10) List<@Size(max = 24) String> tags,
            @Size(max = 16) String viewAccess,
            PollRequest poll
    ) { }

    record PollRequest(String kind, Integer durationDays, @Size(max = 8) List<@Size(max = 64) String> options) { }

    record VotePollRequest(@jakarta.validation.constraints.NotEmpty @Size(max = 8) List<Long> optionIds) { }

    record ScoreRequest(int delta) { }


    private static TopicSort parseSort(String sort) {
        return switch (sort == null ? "" : sort.toLowerCase()) {
            case "newest" -> TopicSort.NEWEST;
            case "hot" -> TopicSort.HOT;
            case "score" -> TopicSort.SCORE;
            default -> TopicSort.LATEST_REPLY;
        };
    }

    /** 无法识别的 filter 退化为 ALL，不报错——列表接口对脏参数要宽容。 */
    private static TopicFilter parseFilter(String filter) {
        return switch (filter == null ? "" : filter.toLowerCase()) {
            case "featured", "essence" -> TopicFilter.FEATURED;
            case "question" -> TopicFilter.QUESTION;
            case "solved" -> TopicFilter.SOLVED;
            case "poll" -> TopicFilter.POLL;
            case "following" -> TopicFilter.FOLLOWING;
            default -> TopicFilter.ALL;
        };
    }

    private static TopicType parseType(String type) {
        return "QUESTION".equalsIgnoreCase(type) ? TopicType.QUESTION : TopicType.DISCUSSION;
    }

    private static ForumTopicUseCase.PollSpec toPollSpec(PollRequest poll) {
        return poll == null
                ? null
                : new ForumTopicUseCase.PollSpec(poll.kind(), poll.durationDays(), poll.options());
    }

    /** 浏览去重 key：登录用户按 id，游客按客户端 IP 哈希（不落明文 IP）。 */
    private static String viewKey(AuthenticatedUser user, HttpServletRequest request) {
        if (user != null && user.getId() != null && user.getId() > 0) {
            return "u" + user.getId();
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        String ip = forwarded != null && !forwarded.isBlank()
                ? forwarded.split(",")[0].trim()
                : request.getRemoteAddr();
        if (ip == null || ip.isBlank()) return null;
        return "ip:" + sha256Hex(ip).substring(0, 32);
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    /** 应用层不接触安全框架，请求方语境在这里解析成 Viewer。 */
    private static ForumTopicUseCase.Viewer toViewer(AuthenticatedUser user, Authentication authentication) {
        Long id = user == null ? null : user.getId();
        boolean vip = hasAnyRole(authentication, "ROLE_VIP");
        boolean moderator = hasAnyRole(authentication, "ROLE_ADMIN", "ROLE_EDITOR");
        return new ForumTopicUseCase.Viewer(id, vip, moderator);
    }

    /** 管理角色（EDITOR/ADMIN）在先审后发开启时直接发布。 */
    private static boolean canBypassReview(Authentication authentication) {
        return hasAnyRole(authentication, "ROLE_ADMIN", "ROLE_EDITOR");
    }

    private static boolean hasAnyRole(Authentication authentication, String... roles) {
        if (authentication == null) return false;
        Set<String> wanted = Set.of(roles);
        return authentication.getAuthorities().stream()
                .anyMatch(authority -> wanted.contains(authority.getAuthority()));
    }

    static long requireUserId(AuthenticatedUser user) {
        if (user == null || user.getId() == null || user.getId() <= 0) {
            throw new BusinessException(401, "请先登录");
        }
        return user.getId();
    }
}
