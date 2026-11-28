package com.eypasoft.euframe.admin.controller;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;

import com.eypasoft.euframe.admin.dto.AdminGrowthDTO;
import com.eypasoft.euframe.admin.service.AdminGrowthService;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@PreAuthorize("hasRole('ADMIN')")
@RequestMapping("/api/v1/admin/growth")
@Validated
public class AdminGrowthController {
    private final AdminGrowthService adminGrowthService;

    public AdminGrowthController(AdminGrowthService adminGrowthService) {
        this.adminGrowthService = adminGrowthService;
    }

    @GetMapping(value = "/levels", produces = "application/json")
    public ApiData<List<GrowthRuleDTO.Level>> getLevels() { return new ApiData<>(adminGrowthService.getAllLevels()); }

    @PostMapping("/levels")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void saveLevel(@Valid @RequestBody GrowthRuleDTO.Level rule) {
        adminGrowthService.saveLevel(rule);
    }

    @DeleteMapping("/levels/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteLevel(@PathVariable @Positive Long id) {
        adminGrowthService.deleteLevel(id);
    }

    @GetMapping(value = "/tasks", produces = "application/json")
    public ApiData<List<GrowthRuleDTO.Task>> getTasks() { return new ApiData<>(adminGrowthService.getAllTasks()); }

    @PostMapping("/tasks")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void saveTask(@Valid @RequestBody GrowthRuleDTO.Task rule) {
        adminGrowthService.saveTask(rule);
    }

    @DeleteMapping("/tasks/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteTask(@PathVariable @Positive Long id) {
        adminGrowthService.deleteTask(id);
    }

    @GetMapping(value = "/signin", produces = "application/json")
    public ApiData<List<GrowthRuleDTO.SignIn>> getSignIn() { return new ApiData<>(adminGrowthService.getSignInConfigs()); }

    @PostMapping("/signin")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void saveSignIn(@Valid @Size(min = 1, max = 31) @RequestBody List<GrowthRuleDTO.SignIn> configs) {
        adminGrowthService.updateSignInConfigs(configs);
    }

    @PostMapping("/users/{userId}/adjust")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void adjustUser(@PathVariable @Positive Long userId,
                                   @Valid @RequestBody AdminGrowthDTO.AdjustReq request,
                                   @AuthenticationPrincipal AuthenticatedUser operator) {
        if (operator == null || operator.getId() == null) throw new BusinessException(401, "请先登录");
        adminGrowthService.adjustUser(userId, request.getAmount(), request.getType(), request.getReason(),
                request.getIdempotencyKey(), operator.getId());
    }
}
