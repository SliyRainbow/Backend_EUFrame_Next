package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.admin.service.AdminContentService;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.content.entity.Resource;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/content")
public class AdminContentController {

    @Autowired
    private AdminContentService adminContentService;

    @GetMapping("/list")
    public Result<Page<Resource>> getContentList(
            @RequestParam(required = false) Integer status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return Result.success(adminContentService.getContentList(status, page, size));
    }

    @GetMapping("/pending")
    public Result<Page<Resource>> getPendingContent(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return Result.success(adminContentService.getPendingContent(page, size));
    }

    @PostMapping("/{id}/review")
    public Result<String> reviewContent(
            @PathVariable Long id,
            @Valid @RequestBody AdminDTO.ReviewRequest request) {
        adminContentService.review(id, request);
        return Result.success("内容审核状态更新成功");
    }
}
