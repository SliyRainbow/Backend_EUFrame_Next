package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.admin.dto.AdminGrowthDTO;
import com.eypasoft.euframe.admin.service.AdminGrowthService;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.user.entity.*;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/admin/growth")
public class AdminGrowthController {

    @Autowired
    private AdminGrowthService adminGrowthService;

    // ================== 等级规则 ==================
    @GetMapping("/levels")
    public Result<List<LevelRule>> getLevels() {
        return Result.success(adminGrowthService.getAllLevels());
    }

    @PostMapping("/levels")
    public Result<Void> saveLevel(@RequestBody LevelRule rule) {
        adminGrowthService.saveLevel(rule);
        return Result.success(null);
    }

    @DeleteMapping("/levels/{id}")
    public Result<Void> deleteLevel(@PathVariable Long id) {
        adminGrowthService.deleteLevel(id);
        return Result.success(null);
    }

    // ================== 任务规则 ==================
    @GetMapping("/tasks")
    public Result<List<TaskRule>> getTasks() {
        return Result.success(adminGrowthService.getAllTasks());
    }

    @PostMapping("/tasks")
    public Result<Void> saveTask(@RequestBody TaskRule rule) {
        adminGrowthService.saveTask(rule);
        return Result.success(null);
    }

    @DeleteMapping("/tasks/{id}")
    public Result<Void> deleteTask(@PathVariable Long id) {
        adminGrowthService.deleteTask(id);
        return Result.success(null);
    }

    // ================== 签到配置 ==================
    @GetMapping("/signin")
    public Result<List<SignInConfig>> getSignIn() {
        return Result.success(adminGrowthService.getSignInConfigs());
    }

    @PostMapping("/signin")
    public Result<Void> saveSignIn(@RequestBody List<SignInConfig> configs) {
        adminGrowthService.updateSignInConfigs(configs);
        return Result.success(null);
    }

    // ================== 用户干预 ==================
    @PostMapping("/users/{userId}/adjust")
    public Result<Void> adjustUser(
            @PathVariable Long userId,
            @Valid @RequestBody AdminGrowthDTO.AdjustReq req) {

        adminGrowthService.adjustUser(userId, req.getAmount(), req.getType(), req.getReason());
        return Result.success(null);
    }
}