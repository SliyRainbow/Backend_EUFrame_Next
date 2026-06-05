package com.eypasoft.euframe.user.controller;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.user.dto.UserProfileResponse;
import com.eypasoft.euframe.user.dto.UserUpdateDTO;
import com.eypasoft.euframe.user.entity.User;
import com.eypasoft.euframe.user.entity.UserTransaction;
import com.eypasoft.euframe.user.service.UserService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/users")
public class UserController {

    @Autowired
    private UserService userService;

    @Autowired
    private RateLimiter rateLimiter;

    private Long getCurrentUserId() {
        Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        if (principal instanceof User) {
            return ((User) principal).getId();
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
    public Result<UserProfileResponse> getUserProfile(@PathVariable Long id) {
        Long currentUserId = getCurrentUserId();
        UserProfileResponse profile = userService.getUserProfile(id, currentUserId);
        if (profile == null) return Result.error(404, "用户不存在");
        return Result.success(profile);
    }

    // 【修改点】返回 Page<UserProfileResponse>
    @GetMapping("/{id}/followers")
    public Result<Page<UserProfileResponse>> getUserFollowers(
            @PathVariable Long id,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return Result.success(userService.getFollowers(id, page, size));
    }

    // 【修改点】返回 Page<UserProfileResponse>
    @GetMapping("/{id}/following")
    public Result<Page<UserProfileResponse>> getUserFollowing(
            @PathVariable Long id,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return Result.success(userService.getFollowing(id, page, size));
    }

    @PostMapping("/{id}/follow")
    public Result<Map<String, Boolean>> toggleFollow(@PathVariable Long id) {
        Long currentUserId = getCurrentUserId();
        if (currentUserId == null) return Result.error(401, "未登录");
        boolean followed = userService.followUser(currentUserId, id);
        return Result.success(Map.of("followed", followed));
    }

    @GetMapping("/me/wallet/history")
    public Result<List<UserTransaction>> getWalletHistory(@RequestParam(defaultValue = "BALANCE") String type) {
        Long userId = getCurrentUserId();
        if (userId == null) return Result.error(401, "未登录");
        return Result.success(userService.getWalletHistory(userId, type));
    }
}
