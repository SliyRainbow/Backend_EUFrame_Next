package com.eypasoft.euframe.user.growth.adapter.in.web;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.growth.application.query.GrowthViews;
import com.eypasoft.euframe.user.dto.GrowthRuleDTO;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.user.growth.application.port.in.UserGrowthUseCase;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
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
@RequestMapping("/api/growth")
public class UserGrowthController {

    private final UserGrowthUseCase userGrowthService;

    public UserGrowthController(UserGrowthUseCase userGrowthService) {
        this.userGrowthService = userGrowthService;
    }

    private Long requireCurrentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof AuthenticatedUser user
                && user.getId() != null && user.getId() > 0) {
            return user.getId();
        }
        throw new BusinessException(401, "api.authentication_required", "未登录");
    }

    /**
     * 拉取签到日历视图。year/month 不传时返回当前月。
     */
    @GetMapping("/signin/calendar")
    public Result<GrowthViews.SignInCalendarVO> getSignInCalendar(
            @RequestParam(required = false) Integer year,
            @RequestParam(required = false) Integer month
    ) {
        Long userId = requireCurrentUserId();
        return Result.success(userGrowthService.getSignInCalendar(userId, year, month));
    }

    /**
     * 执行今日签到。重复签到由 service 抛出 BusinessException("今日已签到")。
     */
    @PostMapping("/signin")
    public Result<GrowthViews.SignInResultVO> signIn() {
        Long userId = requireCurrentUserId();
        return Result.success(userGrowthService.performSignIn(userId));
    }

    /**
     * 用户成长中心聚合数据。
     */
    @GetMapping("/stats")
    public Result<GrowthViews.UserGrowthStatsVO> getUserGrowthStats() {
        Long userId = requireCurrentUserId();
        return Result.success(userGrowthService.getUserGrowthStats(userId));
    }

    /**
     * 公开等级规则。普通用户也可访问。
     */
    @GetMapping("/levels")
    public Result<List<GrowthRuleDTO.Level>> getLevelRules() {
        return Result.success(userGrowthService.getLevelRules());
    }
}
