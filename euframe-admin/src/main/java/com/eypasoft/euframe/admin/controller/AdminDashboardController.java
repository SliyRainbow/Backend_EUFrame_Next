package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.admin.service.AdminDashboardService;
import com.eypasoft.euframe.common.response.ApiData;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端系统仪表盘控制器：聚合全站核心运营 KPI 与侧栏/工作台实时待办角标计数。
 */
@RestController
@Validated
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/v1/admin/dashboard")
public class AdminDashboardController {

    private final AdminDashboardService dashboardService;

    public AdminDashboardController(AdminDashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @GetMapping(value = "/stats", produces = "application/json")
    public ApiData<AdminDTO.DashboardStats> getDashboardStats() {
        return new ApiData<>(dashboardService.getStats());
    }

    @GetMapping(value = "/badges", produces = "application/json")
    public ApiData<AdminDTO.DashboardBadges> getDashboardBadges(Authentication authentication) {
        boolean administrator = authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
        return new ApiData<>(dashboardService.getBadges(administrator));
    }
}
