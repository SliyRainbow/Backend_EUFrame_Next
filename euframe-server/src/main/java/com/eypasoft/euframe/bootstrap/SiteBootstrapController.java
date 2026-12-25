package com.eypasoft.euframe.bootstrap;

import com.eypasoft.euframe.common.response.ApiData;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 首次建站安装向导接口。
 *
 * <p>{@code GET} 返回站点是否已经完成安装；{@code POST} 仅在未初始化状态下允许一次性创建首个超级管理员并写入基础站点设置，
 * 安装完成标记写入后恒定返回 {@code 409} 拒绝重复执行。</p>
 */
@RestController
@RequestMapping("/api/v1/system/bootstrap")
public class SiteBootstrapController {

    private final SiteBootstrapService bootstrapService;

    public SiteBootstrapController(SiteBootstrapService bootstrapService) {
        this.bootstrapService = bootstrapService;
    }

    @GetMapping(produces = "application/json")
    public ApiData<SiteBootstrapService.BootstrapStatus> status() {
        return new ApiData<>(bootstrapService.status());
    }

    @PostMapping(consumes = "application/json", produces = "application/json")
    public ApiData<SiteBootstrapService.BootstrapResult> initialize(
            @RequestBody SiteBootstrapService.BootstrapCommand request
    ) {
        return new ApiData<>(bootstrapService.initialize(request));
    }
}
