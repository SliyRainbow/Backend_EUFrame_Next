package com.eypasoft.euframe.user.growth.adapter.in.web;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.user.growth.application.query.GrowthViews;
import com.eypasoft.euframe.user.dto.GrowthRuleDTO;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.user.growth.application.port.in.UserGrowthUseCase;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 用户成长与签到接口。身份从 Spring Security 认证主体读取，Cookie 认证由统一过滤器处理。
 */
@RestController
@RequestMapping("/api/v1/growth")
@Validated
public class UserGrowthController {

    private final UserGrowthUseCase userGrowthService;

    public UserGrowthController(UserGrowthUseCase userGrowthService) {
        this.userGrowthService = userGrowthService;
    }

    private static AuthenticatedUser currentPrincipal() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof AuthenticatedUser user) {
            return user;
        }
        return null;
    }

    /**
     * 拉取签到日历视图。year/month 不传时返回当前月。
     */
    @GetMapping(value = "/signin/calendar", produces = "application/json")
    public ApiData<GrowthViews.SignInCalendarVO> getSignInCalendar(
            @RequestParam(required = false) Integer year,
            @RequestParam(required = false) Integer month
    ) {
        long userId = AuthenticatedPrincipals.requirePositiveUserId(currentPrincipal(), "api.authentication_required", "未登录");
        return new ApiData<>(userGrowthService.getSignInCalendar(userId, year, month));
    }

    /**
     * 执行今日签到。重复签到由 service 抛出 BusinessException("今日已签到")。
     */
    @PostMapping(value = "/signin", produces = "application/json")
    public ApiData<GrowthViews.SignInResultVO> signIn() {
        long userId = AuthenticatedPrincipals.requirePositiveUserId(currentPrincipal(), "api.authentication_required", "未登录");
        return new ApiData<>(userGrowthService.performSignIn(userId));
    }

    /**
     * 用户成长中心聚合数据。
     */
    @GetMapping(value = "/stats", produces = "application/json")
    public ApiData<GrowthViews.UserGrowthStatsVO> getUserGrowthStats() {
        long userId = AuthenticatedPrincipals.requirePositiveUserId(currentPrincipal(), "api.authentication_required", "未登录");
        return new ApiData<>(userGrowthService.getUserGrowthStats(userId));
    }

    /**
     * 分页拉取当前用户近 30 天内的经验变动记录。页码对外 1 起、对内 0 起。
     */
    @GetMapping(value = "/experience", produces = "application/json")
    public ApiData<PageResult<GrowthViews.ExpLogVO>> getExperienceLogs(
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size
    ) {
        long userId = AuthenticatedPrincipals.requirePositiveUserId(currentPrincipal(), "api.authentication_required", "未登录");
        return new ApiData<>(userGrowthService.getExperienceLogs(userId, new PageWindow(page - 1, size)));
    }

    /**
     * 公开等级规则。普通用户也可访问。
     */
    @GetMapping(value = "/levels", produces = "application/json")
    public ApiData<List<GrowthRuleDTO.Level>> getLevelRules() {
        return new ApiData<>(userGrowthService.getLevelRules());
    }
}
