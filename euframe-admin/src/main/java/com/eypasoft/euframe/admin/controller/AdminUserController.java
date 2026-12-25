package com.eypasoft.euframe.admin.controller;

import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.security.access.prepost.PreAuthorize;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.admin.service.AdminUserService;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.ApiData;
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
@RequestMapping("/api/v1/admin/users")
@Validated
public class AdminUserController {

    private final AdminUserService adminUserService;

    public AdminUserController(AdminUserService adminUserService) {
        this.adminUserService = adminUserService;
    }

    @GetMapping(produces = "application/json")
    public ApiData<PageResult<AdminDTO.AdminUserView>> getUserList(
            @RequestParam(required = false) @Size(max = 100) String keyword,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(100) int size,
            @AuthenticationPrincipal AuthenticatedAccount operator) {
        return new ApiData<>(adminUserService.getUserList(keyword, page, size, operator));
    }

    @PatchMapping(value = "/{id}", produces = "application/json")
    public ApiData<String> updateUser(
            @PathVariable @Positive Long id,
            @Valid @RequestBody AdminDTO.UserUpdateReq req,
            @AuthenticationPrincipal AuthenticatedAccount operator) {
        adminUserService.updateUser(id, req, operator);
        return new ApiData<>("用户信息更新成功");
    }

    @PostMapping(value = "/{id}/wallet", produces = "application/json")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiData<String> updateWallet(
            @PathVariable @Positive Long id,
            @Valid @RequestBody AdminDTO.WalletUpdateReq req,
            @AuthenticationPrincipal AuthenticatedAccount operator) {
        adminUserService.updateWallet(id, req, operator);
        return new ApiData<>("资金变动已保存");
    }

    @GetMapping(value = "/{id}", produces = "application/json")
    public ApiData<AdminDTO.AdminUserView> getUserDetail(
            @PathVariable @Positive Long id,
            @AuthenticationPrincipal AuthenticatedAccount operator) {
        return new ApiData<>(adminUserService.getUserDetail(id, operator));
    }

    // ---- 内容分级通行证。授予/撤销与改角色同级敏感（影响他人可见内容范围），
    //      SecurityConfig 将写操作限定 ADMIN，身份模块内部再校验一次。 ----

    @GetMapping(value = "/{id}/pass", produces = "application/json")
    public ApiData<ContentAccessPassAdministration.PassView> getContentAccessPass(@PathVariable @Positive Long id) {
        return new ApiData<>(adminUserService.getContentAccessPass(id));
    }

    @PostMapping(value = "/{id}/pass", produces = "application/json")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiData<ContentAccessPassAdministration.PassView> grantContentAccessPass(
            @PathVariable @Positive Long id,
            @Valid @RequestBody GrantAccessPassRequest req,
            @AuthenticationPrincipal AuthenticatedAccount operator) {
        return new ApiData<>(adminUserService.grantContentAccessPass(
                id, new ContentAccessPassAdministration.GrantCommand(req.maxRating(), req.expiresAt(), req.note()), operator));
    }

    @DeleteMapping(value = "/{id}/pass", produces = "application/json")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiData<String> revokeContentAccessPass(
            @PathVariable @Positive Long id,
            @AuthenticationPrincipal AuthenticatedAccount operator) {
        adminUserService.revokeContentAccessPass(id, operator);
        return new ApiData<>("通行证已撤销");
    }

    public record GrantAccessPassRequest(
            @NotBlank @Size(max = 16) String maxRating,
            Instant expiresAt,
            @Size(max = 500) String note
    ) { }
}
