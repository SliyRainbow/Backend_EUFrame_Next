package com.eypasoft.euframe.user.identity.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.UserProfileResponse;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.UserUpdateDTO;
import com.eypasoft.euframe.user.ledger.adapter.in.web.dto.WalletEntryDTO;
import com.eypasoft.euframe.user.identity.application.FollowRelationService;
import com.eypasoft.euframe.user.identity.application.port.in.UserProfileUseCase;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/users")
@Validated
public class UserController {

    private final UserProfileUseCase userService;
    private final FollowRelationService followRelations;
    private final RateLimiter rateLimiter;

    public UserController(UserProfileUseCase userService, FollowRelationService followRelations, RateLimiter rateLimiter) {
        this.userService = userService;
        this.followRelations = followRelations;
        this.rateLimiter = rateLimiter;
    }

    private Long getCurrentUserId() {
        Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        if (principal instanceof AuthenticatedUser user) {
            return user.getId();
        }
        return null;
    }

    @GetMapping("/me")
    public Result<UserProfileResponse> getMyInfo() {
        Long userId = getCurrentUserId();
        if (userId == null) return Result.error(401, "未登录");
        return Result.success(UserProfileResponse.from(userService.getMyProfile(userId)));
    }

    @PostMapping("/me/update")
    public Result<UserProfileResponse> updateMyProfile(@Valid @RequestBody UserUpdateDTO dto) {
        Long userId = getCurrentUserId();
        if (userId == null) return Result.error(401, "未登录");
        // 改密路径单独限流：1 小时最多 5 次。覆盖蛮力猜旧密码的场景。
        if (dto.getNewPassword() != null && !dto.getNewPassword().isEmpty()
                && !rateLimiter.tryAcquire("auth:change-pwd:user:" + userId, 5, 3600)) {
            throw new BusinessException(429, "修改密码过于频繁，请稍后再试");
        }
        return Result.success(UserProfileResponse.from(userService.updateProfile(userId, dto.toCommand())));
    }

    @GetMapping("/{id}")
    public Result<UserProfileResponse> getUserProfile(@PathVariable @Positive Long id) {
        Long currentUserId = getCurrentUserId();
        UserProfileResponse profile = UserProfileResponse.from(userService.getUserProfile(id, currentUserId));
        if (profile == null) return Result.error(404, "用户不存在");
        return Result.success(profile);
    }

    @GetMapping("/{id}/followers")
    public Result<PageResult<UserProfileResponse>> getUserFollowers(
            @PathVariable @Positive Long id,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return Result.success(userService.getFollowers(id, getCurrentUserId(), page, size).map(UserProfileResponse::from));
    }

    @GetMapping("/{id}/following")
    public Result<PageResult<UserProfileResponse>> getUserFollowing(
            @PathVariable @Positive Long id,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return Result.success(userService.getFollowing(id, getCurrentUserId(), page, size).map(UserProfileResponse::from));
    }

    /**
     * 关注（幂等）：已经关注时照样返回成功。
     *
     * <p>关注与取消是两个动词，不提供翻转：翻转依赖页面上的状态是最新的，稍一过时
     * （在另一个标签页里取关过），「取消关注」就会变成重新关注。</p>
     */
    @PutMapping("/{id}/follow")
    public Result<Map<String, Boolean>> follow(@PathVariable @Positive Long id) {
        Long currentUserId = getCurrentUserId();
        if (currentUserId == null) return Result.error(401, "未登录");
        followRelations.follow(currentUserId, id);
        return Result.success(Map.of("followed", true));
    }

    /** 取消关注（幂等）：本来没关注时照样返回成功。 */
    @DeleteMapping("/{id}/follow")
    public Result<Map<String, Boolean>> unfollow(@PathVariable @Positive Long id) {
        Long currentUserId = getCurrentUserId();
        if (currentUserId == null) return Result.error(401, "未登录");
        followRelations.unfollow(currentUserId, id);
        return Result.success(Map.of("followed", false));
    }

    @GetMapping("/me/wallet/history")
    public Result<PageResult<WalletEntryDTO>> getWalletHistory(
            @RequestParam(defaultValue = "BALANCE") @Pattern(regexp = "^(BALANCE|POINTS)$") String type,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        Long userId = getCurrentUserId();
        if (userId == null) return Result.error(401, "未登录");
        return Result.success(userService.getWalletHistory(userId, type, page, size).map(WalletEntryDTO::from));
    }
}
