package com.eypasoft.euframe.discovery.feed.following.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.content.api.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.discovery.feed.following.application.port.in.FollowingTimelineFilter;
import com.eypasoft.euframe.discovery.feed.following.application.port.in.FollowingViewer;
import com.eypasoft.euframe.discovery.feed.following.application.port.in.GetFollowingTimelineUseCase;
import com.eypasoft.euframe.discovery.feed.following.application.port.in.SuggestCreatorsUseCase;
import com.eypasoft.euframe.discovery.feed.following.application.query.FollowingTimelineView;
import com.eypasoft.euframe.discovery.feed.following.application.query.SuggestedCreatorView;
import com.eypasoft.euframe.discovery.feed.following.domain.TimelineSource;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 首页「关注」频道。整组路由在 SecurityConfig 里要求登录。 */
@RestController
@RequestMapping("/api/v1/feed/following")
@Validated
public class FollowingFeedController {
    private final GetFollowingTimelineUseCase timeline;
    private final SuggestCreatorsUseCase suggestions;
    private final GetViewerContentRatingUseCase viewerRatings;

    public FollowingFeedController(GetFollowingTimelineUseCase timeline,
                                   SuggestCreatorsUseCase suggestions,
                                   GetViewerContentRatingUseCase viewerRatings) {
        this.timeline = timeline;
        this.suggestions = suggestions;
        this.viewerRatings = viewerRatings;
    }

    /**
     * @param source 只看作品（CONTENT）或只看帖子（FORUM_TOPIC）；不传为全部
     * @param author 只看某一位关注的人；不传为全部
     */
    @GetMapping(produces = "application/json")
    public ApiData<FollowingTimelineView.Page> timeline(
            @RequestParam(required = false) @Size(max = 128) String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size,
            @RequestParam(required = false) TimelineSource source,
            @RequestParam(required = false) @Positive Long author,
            @AuthenticationPrincipal AuthenticatedAccount viewer
    ) {
        return new ApiData<>(timeline.timeline(viewerOf(viewer), cursor, size, new FollowingTimelineFilter(source, author)));
    }

    @GetMapping(value = "/suggestions", produces = "application/json")
    public ApiData<List<SuggestedCreatorView>> suggestedCreators(
            @RequestParam(defaultValue = "8") @Min(1) @Max(24) int size,
            @AuthenticationPrincipal AuthenticatedAccount viewer
    ) {
        return new ApiData<>(suggestions.suggest(viewerOf(viewer), size));
    }

    private FollowingViewer viewerOf(AuthenticatedAccount account) {
        // 路由本身要求登录；这里再挡一次，匹配规则哪天被改松也不会拿空主体去查别人的关注
        AuthenticatedAccount authenticated = AuthenticatedPrincipals.requireAccount(account, "请先登录");
        return new FollowingViewer(authenticated.getId(), viewerRatings.viewerRating(authenticated),
                ForumSearchViewer.ofAccount(authenticated.getId(), authenticated.getRole()));
    }
}
