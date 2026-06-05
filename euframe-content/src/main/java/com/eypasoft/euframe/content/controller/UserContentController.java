package com.eypasoft.euframe.content.controller;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.content.service.ResourceService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/users")
public class UserContentController {

    @Autowired
    private ResourceService resourceService;

    /**
     * 获取某用户发布的评论（物理分页版）
     */
    @GetMapping("/{userId}/comments")
    public Result<Page<Map<String, Object>>> getUserComments(
            @PathVariable Long userId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {

        return Result.success(resourceService.getUserCommentsPage(userId, page, size));
    }
}