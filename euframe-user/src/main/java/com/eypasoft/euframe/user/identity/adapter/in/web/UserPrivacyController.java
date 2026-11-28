package com.eypasoft.euframe.user.identity.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.user.identity.application.port.in.ManageUserPrivacyUseCase;
import com.eypasoft.euframe.user.identity.application.privacy.UserPrivacyChange;
import com.eypasoft.euframe.user.identity.application.privacy.UserPrivacySettings;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/me/privacy")
public class UserPrivacyController {
    private final ManageUserPrivacyUseCase settings;

    public UserPrivacyController(ManageUserPrivacyUseCase settings) { this.settings = settings; }

    @GetMapping(produces = "application/json")
    public ApiData<UserPrivacySettings> get(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(settings.get(ownerId(user)));
    }

    @PatchMapping(produces = "application/json")
    public ApiData<UserPrivacySettings> update(@AuthenticationPrincipal AuthenticatedUser user, @RequestBody UserPrivacyChange change) {
        return new ApiData<>(settings.update(ownerId(user), change));
    }

    private static long ownerId(AuthenticatedUser user) {
        if (user == null || user.getId() == null || user.getId() <= 0) throw new BusinessException(401, "请先登录");
        return user.getId();
    }
}
