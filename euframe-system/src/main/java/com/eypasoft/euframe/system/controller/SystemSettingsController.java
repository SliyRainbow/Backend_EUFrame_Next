package com.eypasoft.euframe.system.controller;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.system.service.StorageBrowserOriginService;
import com.eypasoft.euframe.system.service.SystemSettingsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 公开站点设置接口（无需登录）。
 *
 * 前台据此渲染：功能模块开关（导航显隐）、站点基础信息（名称/Logo/备案/版权）、
 * 注册策略、公告与维护提示等。仅返回安全白名单字段，详见 {@link SystemSettingsService}。
 *
 * 安全：SecurityConfig 已放行 GET /api/v1/system/**。
 */
@RestController
@RequestMapping("/api/v1/system")
public class SystemSettingsController {

    private final SystemSettingsService systemSettingsService;
    private final StorageBrowserOriginService storageOrigins;

    public SystemSettingsController(SystemSettingsService systemSettingsService,
                                    StorageBrowserOriginService storageOrigins) {
        this.systemSettingsService = systemSettingsService;
        this.storageOrigins = storageOrigins;
    }

    @GetMapping(value = "/settings", produces = "application/json")
    public ApiData<Map<String, Object>> settings() {
        return new ApiData<>(systemSettingsService.getPublicSettings());
    }

    /**
     * 浏览器要直接连到的存储来源（媒体网关、对象存储）。前台服务端定时来读，补进页面内容安全策略的 connect-src：
     * 字幕、歌词跟着内容地址跳到网关或对象存储去读，作品分片直传对象存储。这些来源本就写在每个页面的响应头里，公开无妨。
     */
    @GetMapping(value = "/storage/origins", produces = "application/json")
    public ApiData<BrowserOrigins> storageBrowserOrigins() {
        return new ApiData<>(new BrowserOrigins(storageOrigins.browserOrigins()));
    }

    public record BrowserOrigins(List<String> origins) {
    }
}
