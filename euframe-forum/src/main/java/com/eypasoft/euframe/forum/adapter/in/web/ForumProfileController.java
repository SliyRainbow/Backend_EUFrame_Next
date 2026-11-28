package com.eypasoft.euframe.forum.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.TopicPage;
import com.eypasoft.euframe.forum.application.port.in.ScoreTopicUseCase;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;

/** 个人主页的论坛数据（公开）。 */
@RestController
@RequestMapping("/api/v1/forum/users")
public class ForumProfileController {
    private final ForumTopicUseCase topics;
    private final ScoreTopicUseCase scores;

    public ForumProfileController(ForumTopicUseCase topics, ScoreTopicUseCase scores) {
        this.topics = topics;
        this.scores = scores;
    }

    /** 某用户公开发布的帖子，按发布时间倒序。 */
    @GetMapping(value = "/{userId}/topics", produces = "application/json")
    public ApiData<TopicPage> listUserTopics(
            @PathVariable long userId,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal AuthenticatedAccount viewer
    ) {
        var access = viewer == null ? ForumTopicUseCase.Viewer.GUEST
                : new ForumTopicUseCase.Viewer(viewer.getId(), "VIP".equals(viewer.getRole()),
                "ADMIN".equals(viewer.getRole()) || "EDITOR".equals(viewer.getRole()));
        return new ApiData<>(topics.listByAuthor(userId, cursor, size, access));
    }

    /** 累计评分：该用户所有已发布帖子的评分之和（老站个人页展示的那个数字）。 */
    @GetMapping(value = "/{userId}/score", produces = "application/json")
    public ApiData<Long> authorScore(@PathVariable long userId) {
        return new ApiData<>(scores.authorTotal(userId));
    }
}
