package com.eypasoft.euframe.message.chat.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.message.chat.adapter.in.web.dto.ChatMessageDTO;
import com.eypasoft.euframe.message.chat.adapter.in.web.dto.ConversationDTO;
import com.eypasoft.euframe.message.chat.adapter.in.web.dto.MessageHistoryPageDTO;
import com.eypasoft.euframe.message.chat.application.port.in.ChatMessageUseCase;
import com.eypasoft.euframe.message.chat.application.query.ChatMessageView;
import com.eypasoft.euframe.common.model.PageResult;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/messages")
@Validated
public class MessageController {

    private final ChatMessageUseCase messageService;

    public MessageController(ChatMessageUseCase messageService) {
        this.messageService = messageService;
    }

    @GetMapping(value = "/conversations", produces = "application/json")
    public ApiData<List<ConversationDTO>> getConversations(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "100") @Min(1) @Max(100) int size,
            @RequestParam(required = false) @Size(max = 64) String keyword,
            @RequestParam(defaultValue = "false") boolean unreadOnly) {
        long viewerId = AuthenticatedPrincipals.requireUserId(user, "未登录或 Token 无效");
        return new ApiData<>(messageService.listConversations(viewerId, page, size, keyword, unreadOnly)
                .stream().map(ConversationDTO::from).toList());
    }

    @GetMapping(value = "/unread", produces = "application/json")
    public ApiData<Map<String, Long>> getUnreadTotal(@AuthenticationPrincipal AuthenticatedUser user) {
        long viewerId = AuthenticatedPrincipals.requireUserId(user, "未登录或 Token 无效");
        return new ApiData<>(Map.of("total", messageService.countUnreadTotal(viewerId)));
    }

    @GetMapping(value = "/history", produces = "application/json")
    public ApiData<MessageHistoryPageDTO> getHistory(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam @Positive Long withUserId,
            @RequestParam(required = false) @Positive Long beforeId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "30") @Min(1) @Max(100) int size
    ) {
        long viewerId = AuthenticatedPrincipals.requireUserId(user, "未登录或 Token 无效");
        PageResult<ChatMessageView> result = messageService.historyWithUser(viewerId, withUserId, page, size, beforeId);
        List<ChatMessageDTO> ordered = new ArrayList<>(result.content().stream().map(message -> ChatMessageDTO.from(message, viewerId)).toList());
        Collections.reverse(ordered);
        return new ApiData<>(new MessageHistoryPageDTO(
                ordered,
                result.number(),
                result.size(),
                result.totalElements(),
                !result.last()
        ));
    }

    @PostMapping(value = "/conversations/{otherUserId}/read", produces = "application/json")
    public ApiData<Map<String, Integer>> markConversationAsRead(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable @Positive Long otherUserId,
            @RequestParam @Positive long throughId) {
        long viewerId = AuthenticatedPrincipals.requireUserId(user, "未登录或 Token 无效");
        int affected = messageService.markConversationAsRead(viewerId, otherUserId, throughId);
        return new ApiData<>(Map.of("updated", affected));
    }

    @PostMapping(value = "/{messageId}/recall", produces = "application/json")
    public ApiData<ChatMessageDTO> recallMessage(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable @Positive Long messageId) {
        long viewerId = AuthenticatedPrincipals.requireUserId(user, "未登录或 Token 无效");
        return new ApiData<>(ChatMessageDTO.from(messageService.recallMessage(viewerId, messageId), viewerId));
    }

    @DeleteMapping(value = "/conversations/{otherUserId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void hideConversation(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable @Positive Long otherUserId) {
        long viewerId = AuthenticatedPrincipals.requireUserId(user, "未登录或 Token 无效");
        messageService.hideConversation(viewerId, otherUserId);
    }
}
