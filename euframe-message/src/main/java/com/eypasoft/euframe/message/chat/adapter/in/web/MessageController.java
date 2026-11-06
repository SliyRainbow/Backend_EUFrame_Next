package com.eypasoft.euframe.message.chat.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.message.chat.adapter.in.web.dto.ChatMessageDTO;
import com.eypasoft.euframe.message.chat.adapter.in.web.dto.ConversationDTO;
import com.eypasoft.euframe.message.chat.adapter.in.web.dto.MessageHistoryPageDTO;
import com.eypasoft.euframe.message.chat.application.MessageService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import org.springframework.data.domain.Page;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/messages")
@Validated
public class MessageController {

    private final MessageService messageService;

    public MessageController(MessageService messageService) {
        this.messageService = messageService;
    }

    @GetMapping("/conversations")
    public Result<List<ConversationDTO>> getConversations(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "100") @Min(1) @Max(100) int size) {
        return Result.success(messageService.listConversations(currentUserId(), page, size));
    }

    @GetMapping("/unread-total")
    public Result<Map<String, Long>> getUnreadTotal() {
        return Result.success(Map.of("total", messageService.countUnreadTotal(currentUserId())));
    }

    @GetMapping("/history")
    public Result<MessageHistoryPageDTO> getHistory(
            @RequestParam @Positive Long withUserId,
            @RequestParam(required = false) @Positive Long beforeId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "30") @Min(1) @Max(100) int size
    ) {
        Page<ChatMessageDTO> result = messageService.historyWithUser(currentUserId(), withUserId, page, size, beforeId);
        List<ChatMessageDTO> ordered = new ArrayList<>(result.getContent());
        Collections.reverse(ordered);
        return Result.success(new MessageHistoryPageDTO(
                ordered,
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                !result.isLast()
        ));
    }

    @PostMapping("/conversations/{otherUserId}/read")
    public Result<Map<String, Integer>> markConversationAsRead(@PathVariable @Positive Long otherUserId) {
        int affected = messageService.markConversationAsRead(currentUserId(), otherUserId);
        return Result.success(Map.of("updated", affected));
    }

    private Long currentUserId() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new BusinessException(401, "未登录或 Token 无效");
        }
        return user.getId();
    }
}
