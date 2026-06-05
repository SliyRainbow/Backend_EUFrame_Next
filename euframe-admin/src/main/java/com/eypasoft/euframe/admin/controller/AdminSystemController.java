package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.system.entity.SysConfig;
import com.eypasoft.euframe.system.repository.SysConfigRepository;
import com.eypasoft.euframe.system.service.SysConfigService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/admin/system")
public class AdminSystemController {

    @Autowired private SysConfigRepository sysConfigRepository;
    @Autowired private SysConfigService sysConfigService;

    /**
     * 批量返回所有配置项，供管理端设置页一次加载（按 key 装配各分组表单）。
     * 敏感字段（邮件密码 / 存储密钥）一律打码，绝不回传——即便对管理员。
     */
    @GetMapping("/configs")
    public Result<List<SysConfig>> listConfigs() {
        List<SysConfig> masked = sysConfigRepository.findAll().stream()
                .map(sysConfigService::maskSensitive)
                .toList();
        return Result.success(masked);
    }

    @GetMapping("/config/{key}")
    public Result<SysConfig> getConfig(@PathVariable String key) {
        return Result.success(
                sysConfigRepository.findById(key)
                        .map(sysConfigService::maskSensitive)
                        .orElse(null)
        );
    }

    @PostMapping("/config")
    public Result<Void> saveConfig(@RequestBody SysConfig config) {
        sysConfigService.saveConfig(
                config.getConfigKey(),
                config.getConfigName(),
                config.getConfigValue(),
                config.getDescription()
        );
        // 【修正点】传入 null
        return Result.success(null);
    }
}
