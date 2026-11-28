package com.eypasoft.euframe.user.theme.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.user.theme.application.ThemeService;
import com.eypasoft.euframe.user.theme.application.ThemeView;
import com.eypasoft.euframe.user.theme.domain.ThemeSettings;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 我的主题：每人一份，只动当前用户自己的（{@code /api/v1/me/**} 要登录）。
 *
 * <p>请求体里的设置直接按领域记录读：构造时就逐项校验，不合规的值按业务错误回 400 并说明哪里不对。</p>
 */
@RestController
@RequestMapping("/api/v1/me/theme")
@Validated
public class MyThemeController {

    private final ThemeService themes;

    public MyThemeController(ThemeService themes) {
        this.themes = themes;
    }

    /** 自己的主题，用没用着都给；还没做过时 data 为空。 */
    @GetMapping(produces = "application/json")
    public ApiData<ThemeView> theme(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(themes.themeOf(requireLogin(user)).orElse(null));
    }

    /** 整份保存，并决定用不用它。 */
    @PutMapping(produces = "application/json")
    public ApiData<ThemeView> save(@Valid @RequestBody SaveRequest request,
                                  @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(themes.save(requireLogin(user), request.enabled(), request.settings()));
    }

    /** 删掉自己的主题，回到站点默认的样子。 */
    @DeleteMapping(produces = "application/json")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reset(@AuthenticationPrincipal AuthenticatedUser user) {
        themes.reset(requireLogin(user));
    }

    private static long requireLogin(AuthenticatedUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "theme.login_required", "请先登录");
        }
        return user.getId();
    }

    record SaveRequest(@NotNull Boolean enabled, @NotNull ThemeSettings settings) { }
}
