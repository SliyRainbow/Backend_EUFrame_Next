package com.eypasoft.euframe.recommendation.privacy.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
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
@RequestMapping("/api/recommendations/privacy-setting")
public class PrivacySettingController {
    private final ManagePrivacySettingUseCase settings;

    public PrivacySettingController(ManagePrivacySettingUseCase settings) {
        this.settings = settings;
    }

    @GetMapping
    public Result<PrivacySetting> get(@AuthenticationPrincipal AuthenticatedAccount viewer) {
        return Result.success(settings.settingOf(userIdOf(viewer)));
    }

    /** 两项都要给：整份替换，前端不必先读再合并，也不会因为漏传一项被悄悄打开或关掉。 */
    @PutMapping
    public Result<PrivacySetting> update(@Valid @RequestBody UpdateRequest request,
                                         @AuthenticationPrincipal AuthenticatedAccount viewer) {
        return Result.success(settings.update(userIdOf(viewer),
                new PrivacySetting(request.historyEnabled(), request.personalizedEnabled())));
    }

    public record UpdateRequest(@NotNull Boolean historyEnabled, @NotNull Boolean personalizedEnabled) { }

    private static long userIdOf(AuthenticatedAccount viewer) {
        // 路由本身要求登录；这里再挡一次，匹配规则哪天被改松也不会拿空主体去读写别人的设置
        if (viewer == null || viewer.getId() == null) throw new BusinessException(401, "请先登录");
        return viewer.getId();
    }
}
