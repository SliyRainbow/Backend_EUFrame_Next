package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.admin.service.AdminUserService;
import com.eypasoft.euframe.common.response.Result;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/users")
public class AdminUserController {

    @Autowired
    private AdminUserService adminUserService;

    @GetMapping
    public Result<Page<AdminDTO.AdminUserView>> getUserList(
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return Result.success(adminUserService.getUserList(keyword, page, size));
    }

    @PostMapping("/{id}/update")
    public Result<String> updateUser(
            @PathVariable Long id,
            @Valid @RequestBody AdminDTO.UserUpdateReq req) {
        adminUserService.updateUser(id, req);
        return Result.success("用户信息更新成功");
    }

    @PostMapping("/{id}/wallet")
    public Result<String> updateWallet(
            @PathVariable Long id,
            @Valid @RequestBody AdminDTO.WalletUpdateReq req) {
        adminUserService.updateWallet(id, req);
        return Result.success("资金变动已保存");
    }

    @GetMapping("/{id}")
    public Result<AdminDTO.AdminUserView> getUserDetail(@PathVariable Long id) {
        return Result.success(adminUserService.getUserDetail(id));
    }
}
