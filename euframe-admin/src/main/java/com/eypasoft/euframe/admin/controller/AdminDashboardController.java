package com.eypasoft.euframe.admin.controller;

import org.springframework.security.access.prepost.PreAuthorize;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.admin.service.AdminDashboardService;
import com.eypasoft.euframe.common.response.ApiData;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端：系统仪表盘控制器
 * 负责聚合全站核心数据指标，提供全局统计视图支持
 */
@RestController
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/v1/admin/dashboard")
public class AdminDashboardController {

    private final AdminDashboardService dashboardService;

    public AdminDashboardController(AdminDashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    /**
     * 获取管理后台仪表盘全局统计数据
     * 包含用户总数、内容总数、待审核数量等核心 KPI
     *
     * @return 包含多维度指标的 DashboardStats 对象
     */
    @GetMapping(value = "/stats", produces = "application/json")
    public ApiData<AdminDTO.DashboardStats> getDashboardStats() {
        return new ApiData<>(dashboardService.getStats());
    }
}
