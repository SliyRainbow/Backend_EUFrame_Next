package com.eypasoft.euframe.discovery.feed.following.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.discovery.feed.following.application.port.in.FollowingViewer;
import com.eypasoft.euframe.discovery.feed.following.application.query.FollowingTimelineView;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FollowingFeedControllerTest {

    @Test
    void resolvesTheViewersContentRatingAndForumAccessFromTheLogin() {
        AtomicReference<FollowingViewer> seen = new AtomicReference<>();
        var controller = new FollowingFeedController(
                (viewer, cursor, size, filter) -> {
                    seen.set(viewer);
                    return FollowingTimelineView.Page.empty(false);
                },
                (viewer, size) -> List.of(),
                account -> "VIP".equals(account.getRole()) ? ContentRating.ADULT : ContentRating.TEEN);

        controller.timeline(null, 20, null, null, account(7L, "VIP"));

        assertThat(seen.get()).isEqualTo(new FollowingViewer(7L, ContentRating.ADULT, new ForumSearchViewer(7L, true, false)));
    }

    @Test
    void refusesToRunWithoutAnAuthenticatedViewerEvenIfTheRouteWereLeftOpen() {
        var controller = new FollowingFeedController(
                (viewer, cursor, size, filter) -> { throw new AssertionError("must not query"); },
                (viewer, size) -> { throw new AssertionError("must not query"); },
                account -> ContentRating.GENERAL);

        assertThatThrownBy(() -> controller.timeline(null, 20, null, null, null))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(401));
        assertThatThrownBy(() -> controller.suggestedCreators(8, null))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(401));
    }

    private static AuthenticatedAccount account(Long id, String role) {
        return new AuthenticatedAccount() {
            @Override public Long getId() { return id; }
            @Override public String getUsername() { return "user" + id; }
            @Override public String getNickname() { return "用户" + id; }
            @Override public String getRole() { return role; }
            @Override public Integer getStatus() { return 1; }
            @Override public Long getTokenVersion() { return 0L; }
        };
    }
}
