package com.eypasoft.euframe.forum.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.security.ViewerKeyResolver;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import jakarta.validation.constraints.NotEmpty;
import java.util.Locale;

@RestController
@RequestMapping("/api/v1/forum/topics")
public class ForumTopicController {
    private final ForumTopicUseCase topics;
    private final ScoreTopicUseCase scores;
    private final ViewerKeyResolver viewerKeys;

    public ForumTopicController(ForumTopicUseCase topics, ScoreTopicUseCase scores, ViewerKeyResolver viewerKeys) {
        this.topics = topics;
        this.scores = scores;
        this.viewerKeys = viewerKeys;
    }

    @GetMapping(produces = "application/json")
    public ApiData<TopicPage> listTopics(
            @RequestParam(required = false) String board,
            @RequestParam(defaultValue = "latest-reply") String sort,
            @RequestParam(required = false) String filter,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) Long subject,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        // filter=following 需要 viewer；游客走到这里会拿到空列表而不是全站流
        return new ApiData<>(subject == null
                ? topics.listTopics(board, parseSort(sort), parseFilter(filter), toViewer(user, authentication), cursor, size)
                : topics.listTopics(board, parseSort(sort), parseFilter(filter), toViewer(user, authentication), cursor, size, subject));
    }

    /** 我的帖子（含草稿/待审/被驳回），status 可选过滤。字面量路径须先于 /{topicId} 声明习惯放前面。 */
    @GetMapping(value = "/mine", produces = "application/json")
    public ApiData<TopicPage> listMine(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(topics.listMine(AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"), status, cursor, size));
    }

    /** 我收藏的帖子，按收藏时间倒序。 */
    @GetMapping(value = "/favorites", produces = "application/json")
    public ApiData<TopicPage> listFavorites(
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal AuthenticatedUser user, Authentication authentication
    ) {
        return new ApiData<>(topics.listFavorites(
                AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"), cursor, size, toViewer(user, authentication)));
    }

    @GetMapping(value = "/{topicId}", produces = "application/json")
    public ApiData<TopicDetail> getTopic(
            @PathVariable long topicId,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication,
            HttpServletRequest request
    ) {
        return new ApiData<>(topics.getTopic(topicId, toViewer(user, authentication),
                viewerKeys.resolve(user == null ? null : user.getId(), request)));
    }

    @GetMapping(value = "/{topicId}/related", produces = "application/json")
    public ApiData<List<ForumTopicUseCase.TopicSummary>> listRelated(
            @PathVariable long topicId,
            @RequestParam(defaultValue = "5") int size,
            @AuthenticationPrincipal AuthenticatedUser user, Authentication authentication
    ) {
        return new ApiData<>(topics.listRelated(topicId, size, toViewer(user, authentication)));
    }

    @PostMapping(produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiData<TopicDetail>> createTopic(
            @Valid @RequestBody CreateTopicRequest request,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录");
        var topic = topics.createTopic(toViewer(user, authentication),
                new ForumTopicUseCase.CreateTopic(
                        request.board(), request.title(), request.content(),
                        parseType(request.type()), request.coverImage(), request.topic(), request.tags(),
                        request.viewAccess(), toPollSpec(request.poll()), request.draft()));
        return ResponseEntity.created(URI.create("/api/v1/forum/topics/" + topic.id()))
                .body(new ApiData<>(topic));
    }

    @PutMapping(value = "/{topicId}", produces = "application/json")
    public ApiData<TopicDetail> updateTopic(
            @PathVariable long topicId,
            @Valid @RequestBody UpdateTopicRequest request,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录");
        return new ApiData<>(topics.updateTopic(toViewer(user, authentication), topicId,
                new ForumTopicUseCase.UpdateTopic(
                        request.board(), request.title(), request.content(),
                        request.type() == null ? null : parseType(request.type()),
                        request.coverImage(), request.topic(), request.tags(),
                        request.viewAccess(), toPollSpec(request.poll()), request.version())));
    }

    @PostMapping(value = "/{topicId}/publish", produces = "application/json")
    public ApiData<TopicDetail> publishTopic(
            @PathVariable long topicId,
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录");
        return new ApiData<>(topics.publishTopic(toViewer(user, authentication), topicId));
    }

    @DeleteMapping(value = "/{topicId}", produces = "application/json")
    public ApiData<Boolean> deleteTopic(
            @PathVariable long topicId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        topics.deleteOwnTopic(AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"), topicId);
        return new ApiData<>(true);
    }

    @PostMapping(value = "/{topicId}/poll/votes", produces = "application/json")
    public ApiData<ForumTopicUseCase.PollView> votePoll(
            @PathVariable long topicId,
            @Valid @RequestBody VotePollRequest request,
            @AuthenticationPrincipal AuthenticatedUser user, Authentication authentication
    ) {
        return new ApiData<>(topics.votePoll(topicId, toViewer(user, authentication), request.optionIds()));
    }

    /** 帖子评分：delta 只接受 +1 / -1，每人对同一帖累计 ±5。 */
    @PostMapping(value = "/{topicId}/score", produces = "application/json")
    public ApiData<ScoreState> rate(
            @PathVariable long topicId,
            @Valid @RequestBody ScoreRequest request,
            @AuthenticationPrincipal AuthenticatedUser user, Authentication authentication
    ) {
        return new ApiData<>(scores.rate(topicId, toViewer(user, authentication), request.delta()));
    }



    @PostMapping(value = "/{topicId}/accept/{replyId}", produces = "application/json")
    public ApiData<Boolean> acceptReply(
            @PathVariable long topicId,
            @PathVariable long replyId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        topics.acceptReply(topicId, replyId, AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"));
        return new ApiData<>(true);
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
            PollRequest poll,
            Long version
    ) { }

    record PollRequest(String kind, Integer durationDays, @Size(max = 8) List<@Size(max = 64) String> options,
                       boolean keepDeadline) { }

    record VotePollRequest(@NotEmpty @Size(max = 8) List<Long> optionIds) { }

    record ScoreRequest(int delta) { }


    private static TopicSort parseSort(String sort) {
        return switch (sort == null ? "" : sort.toLowerCase(Locale.ROOT)) {
            case "newest" -> TopicSort.NEWEST;
            case "hot" -> TopicSort.HOT;
            case "score" -> TopicSort.SCORE;
            default -> TopicSort.LATEST_REPLY;
        };
    }

    /** 无法识别的 filter 退化为 ALL，不报错——列表接口对脏参数要宽容。 */
    private static TopicFilter parseFilter(String filter) {
        return switch (filter == null ? "" : filter.toLowerCase(Locale.ROOT)) {
            case "featured" -> TopicFilter.FEATURED;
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
                : new ForumTopicUseCase.PollSpec(poll.kind(), poll.durationDays(), poll.options(), poll.keepDeadline());
    }

    /** 应用层不接触安全框架，请求方语境在这里解析成 Viewer。 */
    private static ForumTopicUseCase.Viewer toViewer(AuthenticatedUser user, Authentication authentication) {
        return ForumViewerResolver.resolve(user, authentication);
    }
}
