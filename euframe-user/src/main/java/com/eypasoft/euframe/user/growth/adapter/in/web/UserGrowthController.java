package com.eypasoft.euframe.user.growth.adapter.in.web;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.user.growth.adapter.in.web.dto.UserGrowthDTO;
import com.eypasoft.euframe.user.dto.GrowthRuleDTO;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.user.growth.application.UserGrowthService;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 用户成长中心 + 签到对外接口。
 *
 * 鉴权：HttpOnly cookie。JwtAuthenticationFilter 已经把 User 写进 SecurityContext 的 principal，
 * 这里直接从 SecurityContext 拿 userId，不需要再读 Authorization 头（cookie 流程下没这个头）。
 *
 * 历史教训：之前 `@RequestHeader("Authorization") String token` 导致 cookie 鉴权后前端
 * 收到 500——前端走 cookie 不发 Bearer 头，强制要求会让请求直接挂掉。
 */
@RestController
@RequestMapping("/api/growth")
public class UserGrowthController {

    private final UserGrowthService userGrowthService;

    public UserGrowthController(UserGrowthService userGrowthService) {
        this.userGrowthService = userGrowthService;
    }

    private Long getCurrentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) return null;
        Object principal = auth.getPrincipal();
        if (principal instanceof AuthenticatedUser user) {
            return user.getId();
        }
        return null;
    }

    /**
     * 拉取签到日历视图。year/month 不传时返回当前月。
     */
    @GetMapping("/signin/calendar")
    public Result<UserGrowthDTO.SignInCalendarVO> getSignInCalendar(
            @RequestParam(required = false) Integer year,
            @RequestParam(required = false) Integer month
    ) {
        Long userId = getCurrentUserId();
        if (userId == null) return Result.error(401, "未登录");
        return Result.success(userGrowthService.getSignInCalendar(userId, year, month));
    }

    /**
     * 执行今日签到。重复签到由 service 抛出 BusinessException("今日已签到")。
     */
    @PostMapping("/signin")
    public Result<UserGrowthDTO.SignInResultVO> signIn() {
        Long userId = getCurrentUserId();
        if (userId == null) return Result.error(401, "未登录");
        return Result.success(userGrowthService.performSignIn(userId));
    }

    /**
     * 用户成长中心聚合数据。
     */
    @GetMapping("/stats")
    public Result<UserGrowthDTO.UserGrowthStatsVO> getUserGrowthStats() {
        Long userId = getCurrentUserId();
        if (userId == null) return Result.error(401, "未登录");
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
