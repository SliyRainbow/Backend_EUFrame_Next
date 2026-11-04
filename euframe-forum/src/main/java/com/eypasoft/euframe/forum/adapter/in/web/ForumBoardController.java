package com.eypasoft.euframe.forum.adapter.in.web;

import com.eypasoft.euframe.common.response.Result;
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
@RequestMapping("/api/forum/boards")
public class ForumBoardController {
    private final ForumBoardUseCase boards;

    public ForumBoardController(ForumBoardUseCase boards) {
        this.boards = boards;
    }

    @GetMapping
    public Result<List<BoardView>> listBoards(@AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(boards.listBoards(user == null ? null : user.getId()));
    }

    @GetMapping("/{slug}")
    public Result<BoardView> getBoard(
            @PathVariable String slug,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return Result.success(boards.getBoard(slug, user == null ? null : user.getId()));
    }

    /** 关注版块（幂等）。关注与取消是两个动词，不提供翻转。 */
    @PutMapping("/{slug}/follow")
    public Result<FollowStatus> follow(
            @PathVariable String slug,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return Result.success(boards.follow(slug, ForumTopicController.requireUserId(user)));
    }

    /** 取消关注版块（幂等）。 */
    @DeleteMapping("/{slug}/follow")
    public Result<FollowStatus> unfollow(
            @PathVariable String slug,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return Result.success(boards.unfollow(slug, ForumTopicController.requireUserId(user)));
    }
}
