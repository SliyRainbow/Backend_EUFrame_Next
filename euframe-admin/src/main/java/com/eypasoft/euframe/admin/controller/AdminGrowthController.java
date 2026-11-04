package com.eypasoft.euframe.admin.controller;

import org.springframework.security.access.prepost.PreAuthorize;

import com.eypasoft.euframe.admin.dto.AdminGrowthDTO;
import com.eypasoft.euframe.admin.service.AdminGrowthService;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.user.dto.GrowthRuleDTO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@PreAuthorize("hasRole('ADMIN')")
@RequestMapping("/api/admin/growth")
@Validated
public class AdminGrowthController {
    private final AdminGrowthService adminGrowthService;

    public AdminGrowthController(AdminGrowthService adminGrowthService) {
        this.adminGrowthService = adminGrowthService;
    }

    @GetMapping("/levels")
    public Result<List<GrowthRuleDTO.Level>> getLevels() { return Result.success(adminGrowthService.getAllLevels()); }

    @PostMapping("/levels")
    public Result<Void> saveLevel(@Valid @RequestBody GrowthRuleDTO.Level rule) {
        adminGrowthService.saveLevel(rule);
        return Result.success(null);
    }

    @DeleteMapping("/levels/{id}")
    public Result<Void> deleteLevel(@PathVariable @Positive Long id) {
        adminGrowthService.deleteLevel(id);
        return Result.success(null);
    }

    @GetMapping("/tasks")
    public Result<List<GrowthRuleDTO.Task>> getTasks() { return Result.success(adminGrowthService.getAllTasks()); }

    @PostMapping("/tasks")
    public Result<Void> saveTask(@Valid @RequestBody GrowthRuleDTO.Task rule) {
        adminGrowthService.saveTask(rule);
        return Result.success(null);
    }

    @DeleteMapping("/tasks/{id}")
    public Result<Void> deleteTask(@PathVariable @Positive Long id) {
        adminGrowthService.deleteTask(id);
        return Result.success(null);
    }

    @GetMapping("/signin")
    public Result<List<GrowthRuleDTO.SignIn>> getSignIn() { return Result.success(adminGrowthService.getSignInConfigs()); }

    @PostMapping("/signin")
    public Result<Void> saveSignIn(@Valid @Size(min = 1, max = 31) @RequestBody List<GrowthRuleDTO.SignIn> configs) {
        adminGrowthService.updateSignInConfigs(configs);
        return Result.success(null);
    }

    @PostMapping("/users/{userId}/adjust")
    public Result<Void> adjustUser(@PathVariable @Positive Long userId,
                                   @Valid @RequestBody AdminGrowthDTO.AdjustReq request,
                                   @AuthenticationPrincipal AuthenticatedUser operator) {
        if (operator == null || operator.getId() == null) throw new BusinessException(401, "请先登录");
        adminGrowthService.adjustUser(userId, request.getAmount(), request.getType(), request.getReason(),
                request.getIdempotencyKey(), operator.getId());
        return Result.success(null);
    }
}
