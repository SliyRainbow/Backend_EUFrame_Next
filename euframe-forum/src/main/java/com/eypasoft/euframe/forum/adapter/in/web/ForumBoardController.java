package com.eypasoft.euframe.forum.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.forum.application.port.in.ForumBoardUseCase;
import com.eypasoft.euframe.forum.application.port.in.ForumBoardUseCase.BoardView;
import com.eypasoft.euframe.forum.application.port.in.ForumBoardUseCase.FollowStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/forum/boards")
public class ForumBoardController {
    private final ForumBoardUseCase boards;

    public ForumBoardController(ForumBoardUseCase boards) {
        this.boards = boards;
    }

    @GetMapping(produces = "application/json")
    public ApiData<List<BoardView>> listBoards(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(boards.listBoards(user == null ? null : user.getId()));
    }

    @GetMapping(value = "/{slug}", produces = "application/json")
    public ApiData<BoardView> getBoard(
            @PathVariable String slug,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(boards.getBoard(slug, user == null ? null : user.getId()));
    }

    /** 关注版块（幂等）。关注与取消是两个动词，不提供翻转。 */
    @PutMapping(value = "/{slug}/follow", produces = "application/json")
    public ApiData<FollowStatus> follow(
            @PathVariable String slug,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(boards.follow(slug, AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录")));
    }

    /** 取消关注版块（幂等）。 */
    @DeleteMapping(value = "/{slug}/follow", produces = "application/json")
    public ApiData<FollowStatus> unfollow(
            @PathVariable String slug,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(boards.unfollow(slug, AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录")));
    }
}
