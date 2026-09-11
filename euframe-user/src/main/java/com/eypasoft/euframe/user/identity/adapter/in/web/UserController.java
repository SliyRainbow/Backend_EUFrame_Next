package com.eypasoft.euframe.user.identity.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.UserProfileResponse;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.UserUpdateDTO;
import com.eypasoft.euframe.user.ledger.adapter.in.web.dto.WalletEntryDTO;
import com.eypasoft.euframe.user.identity.application.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/users")
@Validated
public class UserController {

    private final UserService userService;
    private final RateLimiter rateLimiter;

    public UserController(UserService userService, RateLimiter rateLimiter) {
        this.userService = userService;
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
        return Result.success(userService.getMyProfile(userId));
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
        return Result.success(userService.updateProfile(userId, dto));
    }

    @GetMapping("/{id}")
    public Result<UserProfileResponse> getUserProfile(@PathVariable @Positive Long id) {
        Long currentUserId = getCurrentUserId();
        UserProfileResponse profile = userService.getUserProfile(id, currentUserId);
        if (profile == null) return Result.error(404, "用户不存在");
        return Result.success(profile);
    }

    // 【修改点】返回 Page<UserProfileResponse>
    @GetMapping("/{id}/followers")
    public Result<PageResult<UserProfileResponse>> getUserFollowers(
            @PathVariable @Positive Long id,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return Result.success(userService.getFollowers(id, page, size));
    }

    // 【修改点】返回 Page<UserProfileResponse>
    @GetMapping("/{id}/following")
    public Result<PageResult<UserProfileResponse>> getUserFollowing(
            @PathVariable @Positive Long id,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return Result.success(userService.getFollowing(id, page, size));
    }

    @PostMapping("/{id}/follow")
    public Result<Map<String, Boolean>> toggleFollow(@PathVariable @Positive Long id) {
        Long currentUserId = getCurrentUserId();
        if (currentUserId == null) return Result.error(401, "未登录");
        boolean followed = userService.followUser(currentUserId, id);
        return Result.success(Map.of("followed", followed));
    }

    @GetMapping("/me/wallet/history")
    public Result<PageResult<WalletEntryDTO>> getWalletHistory(
            @RequestParam(defaultValue = "BALANCE") @Pattern(regexp = "^(BALANCE|POINTS)$") String type,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        Long userId = getCurrentUserId();
        if (userId == null) return Result.error(401, "未登录");
        return Result.success(userService.getWalletHistory(userId, type, page, size));
    }
}
