package com.eypasoft.euframe.user.identity.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.UserProfileResponse;
import com.eypasoft.euframe.user.ledger.adapter.in.web.dto.WalletEntryDTO;
import com.eypasoft.euframe.user.identity.application.FollowRelationService;
import com.eypasoft.euframe.user.identity.application.port.in.UserProfileUseCase;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@Validated
public class UserController {

    private final UserProfileUseCase userService;
    private final FollowRelationService followRelations;

    public UserController(UserProfileUseCase userService, FollowRelationService followRelations) {
        this.userService = userService;
        this.followRelations = followRelations;
    }

    @GetMapping(value = "/api/v1/users/{id}", produces = "application/json")
    public ApiData<UserProfileResponse> getUserProfile(
            @PathVariable @Positive Long id,
            @AuthenticationPrincipal AuthenticatedUser user) {
        Long currentUserId = user == null ? null : user.getId();
        UserProfileResponse profile = UserProfileResponse.from(userService.getUserProfile(id, currentUserId));
        if (profile == null) throw new BusinessException(404, "用户不存在");
        return new ApiData<>(profile);
    }

    @GetMapping(value = "/api/v1/users/{id}/followers", produces = "application/json")
    public ApiData<PageResult<UserProfileResponse>> getUserFollowers(
            @PathVariable @Positive Long id,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @AuthenticationPrincipal AuthenticatedUser user) {
        Long currentUserId = user == null ? null : user.getId();
        return new ApiData<>(userService.getFollowers(id, currentUserId, page, size).map(UserProfileResponse::from));
    }

    @GetMapping(value = "/api/v1/users/{id}/following", produces = "application/json")
    public ApiData<PageResult<UserProfileResponse>> getUserFollowing(
            @PathVariable @Positive Long id,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @AuthenticationPrincipal AuthenticatedUser user) {
        Long currentUserId = user == null ? null : user.getId();
        return new ApiData<>(userService.getFollowing(id, currentUserId, page, size).map(UserProfileResponse::from));
    }

    /**
     * 关注（幂等）：已经关注时照样返回成功。
     *
     * <p>关注与取消是两个动词，不提供翻转：翻转依赖页面上的状态是最新的，稍一过时
     * （在另一个标签页里取关过），「取消关注」就会变成重新关注。</p>
     */
    @PutMapping(value = "/api/v1/users/{id}/follow", produces = "application/json")
    public ApiData<Map<String, Boolean>> follow(
            @PathVariable @Positive Long id,
            @AuthenticationPrincipal AuthenticatedUser user) {
        long currentUserId = AuthenticatedPrincipals.requireUserId(user, "未登录");
        followRelations.follow(currentUserId, id);
        return new ApiData<>(Map.of("followed", true));
    }

    /** 取消关注（幂等）：本来没关注时照样返回成功。 */
    @DeleteMapping(value = "/api/v1/users/{id}/follow", produces = "application/json")
    public ApiData<Map<String, Boolean>> unfollow(
            @PathVariable @Positive Long id,
            @AuthenticationPrincipal AuthenticatedUser user) {
        long currentUserId = AuthenticatedPrincipals.requireUserId(user, "未登录");
        followRelations.unfollow(currentUserId, id);
        return new ApiData<>(Map.of("followed", false));
    }

    @GetMapping(value = "/api/v1/me/wallet/history", produces = "application/json")
    public ApiData<PageResult<WalletEntryDTO>> getWalletHistory(
            @RequestParam(defaultValue = "BALANCE") @Pattern(regexp = "^(BALANCE|POINTS)$") String type,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @AuthenticationPrincipal AuthenticatedUser user) {
        long userId = AuthenticatedPrincipals.requireUserId(user, "未登录");
        return new ApiData<>(userService.getWalletHistory(userId, type, page, size).map(WalletEntryDTO::from));
    }
}
