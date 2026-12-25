package com.eypasoft.euframe.user.identity.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.user.identity.application.port.in.ManageUserBlockUseCase;
import com.eypasoft.euframe.user.identity.application.port.in.ManageUserBlockUseCase.BlockedUserView;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 用户个人黑名单接口：控制双向私信屏蔽。 */
@RestController
@RequestMapping("/api/v1/me/blocks")
public class UserBlockController {

    private final ManageUserBlockUseCase blocks;

    public UserBlockController(ManageUserBlockUseCase blocks) {
        this.blocks = blocks;
    }

    @GetMapping(produces = "application/json")
    public ApiData<List<BlockedUserView>> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(blocks.listBlocked(ownerId(user)));
    }

    @GetMapping(value = "/{targetUserId}", produces = "application/json")
    public ApiData<BlockStatus> status(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable long targetUserId
    ) {
        return new ApiData<>(new BlockStatus(blocks.isBlocked(ownerId(user), targetUserId)));
    }

    @PutMapping("/{targetUserId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void block(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable long targetUserId
    ) {
        blocks.block(ownerId(user), targetUserId);
    }

    @DeleteMapping("/{targetUserId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unblock(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable long targetUserId
    ) {
        blocks.unblock(ownerId(user), targetUserId);
    }

    private static long ownerId(AuthenticatedUser user) {
        if (user == null || user.getId() == null || user.getId() <= 0) {
            throw new BusinessException(401, "请先登录");
        }
        return user.getId();
    }

    public record BlockStatus(boolean blocked) {
    }
}
