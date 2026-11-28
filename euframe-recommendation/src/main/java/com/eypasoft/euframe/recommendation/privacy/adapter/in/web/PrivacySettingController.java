package com.eypasoft.euframe.recommendation.privacy.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.recommendation.privacy.application.port.in.ManagePrivacySettingUseCase;
import com.eypasoft.euframe.recommendation.privacy.domain.PrivacySetting;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 自己的推荐隐私开关。整组路由在 SecurityConfig 里要求登录。 */
@RestController
@RequestMapping("/api/v1/recommendations/privacy")
public class PrivacySettingController {
    private final ManagePrivacySettingUseCase settings;

    public PrivacySettingController(ManagePrivacySettingUseCase settings) {
        this.settings = settings;
    }

    @GetMapping(produces = "application/json")
    public ApiData<PrivacySetting> get(@AuthenticationPrincipal AuthenticatedAccount viewer) {
        return new ApiData<>(settings.settingOf(userIdOf(viewer)));
    }

    /**
 * 两项隐私开关均为必填，按完整配置替换。
 */
    @PutMapping(produces = "application/json")
    public ApiData<PrivacySetting> update(@Valid @RequestBody UpdateRequest request,
                                         @AuthenticationPrincipal AuthenticatedAccount viewer) {
        return new ApiData<>(settings.update(userIdOf(viewer),
                new PrivacySetting(request.historyEnabled(), request.personalizedEnabled())));
    }

    public record UpdateRequest(@NotNull Boolean historyEnabled, @NotNull Boolean personalizedEnabled) { }

    private static long userIdOf(AuthenticatedAccount viewer) {
        // 路由本身要求登录；这里再挡一次，匹配规则哪天被改松也不会拿空主体去读写别人的设置
        if (viewer == null || viewer.getId() == null) throw new BusinessException(401, "请先登录");
        return viewer.getId();
    }
}
