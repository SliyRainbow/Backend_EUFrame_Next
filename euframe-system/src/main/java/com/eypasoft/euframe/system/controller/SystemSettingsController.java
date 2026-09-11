package com.eypasoft.euframe.system.controller;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.system.service.SystemSettingsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 公开站点设置接口（无需登录）。
 *
 * 前台据此渲染：功能模块开关（导航显隐）、站点基础信息（名称/Logo/备案/版权）、
 * 注册策略、公告与维护提示等。仅返回安全白名单字段，详见 {@link SystemSettingsService}。
 *
 * 安全：SecurityConfig 已放行 GET /api/system/**。
 */
@RestController
@RequestMapping("/api/system")
public class SystemSettingsController {

    private final SystemSettingsService systemSettingsService;

    public SystemSettingsController(SystemSettingsService systemSettingsService) {
        this.systemSettingsService = systemSettingsService;
    }

    @GetMapping("/settings")
    public Result<Map<String, Object>> settings() {
        return Result.success(systemSettingsService.getPublicSettings());
    }
}
