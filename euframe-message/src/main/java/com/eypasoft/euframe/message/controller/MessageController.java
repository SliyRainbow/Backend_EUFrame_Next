package com.eypasoft.euframe.message.controller;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.message.dto.ConversationDTO;
import com.eypasoft.euframe.message.entity.ChatMessage;
import com.eypasoft.euframe.message.service.MessageService;
import com.eypasoft.euframe.user.entity.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 消息中心 REST API。鉴权由 Filter 上游完成；这里取到 principal 即视为合法。
 *
 * 端点：
 *   GET  /api/messages/conversations         会话列表
 *   GET  /api/messages/unread-total          全局未读总数（顶栏角标）
 *   GET  /api/messages/history               与某用户的历史消息（分页）
 *   POST /api/messages/conversations/{id}/read  把与某用户的会话整段标已读
 */
@RestController
@RequestMapping("/api/messages")
public class MessageController {

    @Autowired
    private MessageService messageService;

    private User getCurrentUser() {
        try {
            Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
            if (principal instanceof User) {
                return (User) principal;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    @GetMapping("/conversations")
    public Result<List<ConversationDTO>> getConversations() {
        User currentUser = getCurrentUser();
        if (currentUser == null) return Result.error("未登录或 Token 无效");
        return Result.success(messageService.listConversations(currentUser.getId()));
    }

    @GetMapping("/unread-total")
    public Result<Map<String, Long>> getUnreadTotal() {
        User currentUser = getCurrentUser();
        if (currentUser == null) return Result.error("未登录或 Token 无效");
        long total = messageService.countUnreadTotal(currentUser.getId());
        return Result.success(Map.of("total", total));
    }

    @GetMapping("/history")
    public Result<Map<String, Object>> getHistory(
            @RequestParam Long withUserId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "30") int size
    ) {
        User currentUser = getCurrentUser();
        if (currentUser == null) return Result.error("未登录");

        Page<ChatMessage> result = messageService.historyWithUser(currentUser.getId(), withUserId, page, size);

        // 仓储按 id DESC 拉，前端要正序展示，这里反转一次。
        // 注意：Page#getContent() 返回的是不可变 List，必须拷贝一份再 reverse，否则抛 UnsupportedOperationException。
        List<ChatMessage> ordered = new ArrayList<>(result.getContent());
        Collections.reverse(ordered);

        return Result.success(Map.of(
                "list", ordered,
                "page", result.getNumber(),
                "size", result.getSize(),
                "total", result.getTotalElements(),
                "hasMore", !result.isLast()
        ));
    }

    @PostMapping("/conversations/{otherUserId}/read")
    public Result<Map<String, Integer>> markConversationAsRead(@PathVariable Long otherUserId) {
        User currentUser = getCurrentUser();
        if (currentUser == null) return Result.error("未登录");
        int affected = messageService.markConversationAsRead(currentUser.getId(), otherUserId);
        return Result.success(Map.of("updated", affected));
    }
}
