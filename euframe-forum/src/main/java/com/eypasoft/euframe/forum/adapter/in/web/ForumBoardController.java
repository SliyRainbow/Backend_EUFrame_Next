package com.eypasoft.euframe.forum.adapter.in.web;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.forum.application.port.in.ForumBoardUseCase;
import com.eypasoft.euframe.forum.application.port.in.ForumBoardUseCase.BoardView;
import com.eypasoft.euframe.forum.application.port.in.ForumBoardUseCase.FollowStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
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

    @PostMapping("/{slug}/follow")
    public Result<FollowStatus> toggleFollow(
            @PathVariable String slug,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return Result.success(boards.toggleFollow(slug, ForumTopicController.requireUserId(user)));
    }
}
