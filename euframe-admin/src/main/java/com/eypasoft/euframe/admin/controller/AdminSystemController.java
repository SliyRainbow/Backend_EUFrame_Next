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
     */
    @GetMapping("/configs")
    public Result<List<SysConfig>> listConfigs() {
        return Result.success(sysConfigRepository.findAll());
    }

    @GetMapping("/config/{key}")
    public Result<SysConfig> getConfig(@PathVariable String key) {
        return Result.success(sysConfigRepository.findById(key).orElse(null));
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
