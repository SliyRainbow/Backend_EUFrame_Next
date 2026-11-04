package com.eypasoft.euframe.admin.controller;

import org.springframework.security.access.prepost.PreAuthorize;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.admin.service.AdminUserService;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.user.api.ContentAccessPassAdministration;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/admin/users")
@Validated
public class AdminUserController {

    private final AdminUserService adminUserService;

    public AdminUserController(AdminUserService adminUserService) {
        this.adminUserService = adminUserService;
    }

    @GetMapping
    public Result<PageResult<AdminDTO.AdminUserView>> getUserList(
            @RequestParam(required = false) @Size(max = 100) String keyword,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(100) int size) {
        return Result.success(adminUserService.getUserList(keyword, page, size));
    }

    @PostMapping("/{id}/update")
    public Result<String> updateUser(
            @PathVariable @Positive Long id,
            @Valid @RequestBody AdminDTO.UserUpdateReq req,
            @AuthenticationPrincipal AuthenticatedAccount operator) {
        adminUserService.updateUser(id, req, operator);
        return Result.success("用户信息更新成功");
    }

    @PostMapping("/{id}/wallet")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<String> updateWallet(
            @PathVariable @Positive Long id,
            @Valid @RequestBody AdminDTO.WalletUpdateReq req,
            @AuthenticationPrincipal AuthenticatedAccount operator) {
        adminUserService.updateWallet(id, req, operator);
        return Result.success("资金变动已保存");
    }

    @GetMapping("/{id}")
    public Result<AdminDTO.AdminUserView> getUserDetail(@PathVariable @Positive Long id) {
        return Result.success(adminUserService.getUserDetail(id));
    }

    // ---- 内容分级通行证。授予/撤销与改角色同级敏感（影响他人可见内容范围），
    //      SecurityConfig 将写操作限定 ADMIN，身份模块内部再校验一次。 ----

    @GetMapping("/{id}/content-access-pass")
    public Result<ContentAccessPassAdministration.PassView> getContentAccessPass(@PathVariable @Positive Long id) {
        return Result.success(adminUserService.getContentAccessPass(id));
    }

    @PostMapping("/{id}/content-access-pass")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<ContentAccessPassAdministration.PassView> grantContentAccessPass(
            @PathVariable @Positive Long id,
            @Valid @RequestBody GrantAccessPassRequest req,
            @AuthenticationPrincipal AuthenticatedAccount operator) {
        return Result.success(adminUserService.grantContentAccessPass(
                id, new ContentAccessPassAdministration.GrantCommand(req.maxRating(), req.expiresAt(), req.note()), operator));
    }

    @DeleteMapping("/{id}/content-access-pass")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<String> revokeContentAccessPass(
            @PathVariable @Positive Long id,
            @AuthenticationPrincipal AuthenticatedAccount operator) {
        adminUserService.revokeContentAccessPass(id, operator);
        return Result.success("通行证已撤销");
    }

    public record GrantAccessPassRequest(
            @NotBlank @Size(max = 16) String maxRating,
            Instant expiresAt,
            @Size(max = 500) String note
    ) { }
}
