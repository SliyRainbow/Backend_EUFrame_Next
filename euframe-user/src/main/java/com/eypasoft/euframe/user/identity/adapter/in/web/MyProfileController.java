package com.eypasoft.euframe.user.identity.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.UserProfileResponse;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.UserUpdateDTO;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PutMapping;
import jakarta.validation.constraints.NotBlank;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.user.identity.application.command.UpdateProfileCommand;
import com.eypasoft.euframe.user.identity.application.port.in.UserProfileUseCase;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Stable self-profile fields. Credentials, account roles and contact verification have separate use cases. */
@RestController
@RequestMapping("/api/v1/me")
public class MyProfileController {
    private final UserProfileUseCase profiles;
    private final RateLimiter rateLimiter;

    public MyProfileController(UserProfileUseCase profiles, RateLimiter rateLimiter) {
        this.profiles = profiles;
        this.rateLimiter = rateLimiter;
    }

    @GetMapping(value = "/profile", produces = "application/json")
    public ApiData<UserProfileResponse> get(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(UserProfileResponse.from(profiles.getMyProfile(user.getId())));
    }

    @PatchMapping(value = "/profile", produces = "application/json")
    public ApiData<UserProfileResponse> update(@AuthenticationPrincipal AuthenticatedUser user, @Valid @RequestBody UserUpdateDTO change) {
        return new ApiData<>(UserProfileResponse.from(profiles.updateProfile(user.getId(), change.toCommand())));
    }

    public record Password(@NotBlank @Size(max = 100) String oldPassword, @NotBlank @Size(min = 6, max = 64) String newPassword) {
        @Override public String toString() { return "PasswordChange"; }
    }

    @PutMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(@AuthenticationPrincipal AuthenticatedUser user, @Valid @RequestBody Password change) {
        if (!rateLimiter.tryAcquire("auth:change-pwd:user:" + user.getId(), 5, 3600)) {
            throw new BusinessException(429, "修改密码过于频繁，请稍后再试");
        }
        profiles.updateProfile(user.getId(), new UpdateProfileCommand(null, null, null, null, null, null, null,
                null, null, null, null, change.oldPassword(), change.newPassword()));
    }
}
