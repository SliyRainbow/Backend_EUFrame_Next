package com.eypasoft.euframe.forum.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.ReactionStatus;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/me/favorites/topics")
public class MyFavoriteTopicsController {
    private final ForumTopicUseCase topics;
    public MyFavoriteTopicsController(ForumTopicUseCase topics) { this.topics = topics; }

    @PutMapping(value = "/{topicId}", produces = "application/json")
    public ApiData<ReactionStatus> add(@PathVariable @Positive long topicId, @AuthenticationPrincipal AuthenticatedUser user,
                                       Authentication authentication) {
        return new ApiData<>(topics.setFavorite(topicId, ForumViewerResolver.resolve(user, authentication), true));
    }

    @DeleteMapping(value = "/{topicId}", produces = "application/json")
    public ApiData<ReactionStatus> remove(@PathVariable @Positive long topicId, @AuthenticationPrincipal AuthenticatedUser user,
                                       Authentication authentication) {
        return new ApiData<>(topics.setFavorite(topicId, ForumViewerResolver.resolve(user, authentication), false));
    }
}
