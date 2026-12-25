package com.eypasoft.euframe.message.chat.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.message.chat.adapter.in.web.dto.SendChatMessageRequest;
import com.eypasoft.euframe.message.chat.application.port.in.ChatMessageUseCase;
import com.eypasoft.euframe.message.chat.adapter.in.web.dto.ChatMessageDTO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.annotation.SendToUser;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Controller;
import org.springframework.validation.annotation.Validated;

import java.security.Principal;
import java.util.Map;

@Slf4j
@Controller
@Validated
public class ChatController {

    private static final int MAX_ACK_LENGTH = 20;

    private final ChatMessageUseCase messageService;
    private final SimpMessagingTemplate messagingTemplate;

    public ChatController(ChatMessageUseCase messageService) {
        this(messageService, null);
    }

    @Autowired
    public ChatController(ChatMessageUseCase messageService, SimpMessagingTemplate messagingTemplate) {
        this.messageService = messageService;
        this.messagingTemplate = messagingTemplate;
    }

    @MessageMapping("/private-message")
    @SendToUser(value = "/exchange/amq.direct/messages", broadcast = false)
    public ChatMessageDTO handlePrivateMessage(@Valid @Payload SendChatMessageRequest request, Principal principal) {
        Long senderId = authenticatedUserId(principal);
        if (senderId == null) return null;
        try {
            return messageService.sendPrivateMessage(senderId, request.toCommand())
                    .map(message -> ChatMessageDTO.from(message, senderId)).orElse(null);
        } catch (BusinessException ex) {
            if (messagingTemplate != null) {
                messagingTemplate.convertAndSendToUser(
                        String.valueOf(senderId),
                        "/exchange/amq.direct/errors",
                        Map.of(
                                "clientId", request.clientId() == null ? "" : request.clientId(),
                                "code", ex.getStatus(),
                                "message", ex.getMessage() == null ? "私信发送失败" : ex.getMessage()
                        )
                );
            }
            return null;
        }
    }

    @MessageMapping("/ack")
    public void handleAck(@Payload String messageIdText, Principal principal) {
        Long currentUserId = authenticatedUserId(principal);
        if (currentUserId == null || messageIdText == null || messageIdText.length() > MAX_ACK_LENGTH) return;

        try {
            long messageId = Long.parseLong(messageIdText.trim());
            if (messageId > 0) messageService.markMessageAsRead(currentUserId, messageId);
        } catch (NumberFormatException e) {
            log.debug("Reject ack: invalid messageId");
        }
    }

    private Long authenticatedUserId(Principal principal) {
        if (principal == null) {
            log.warn("Reject message frame: missing principal");
            return null;
        }
        try {
            long userId = Long.parseLong(principal.getName());
            return userId > 0 ? userId : null;
        } catch (NumberFormatException e) {
            log.warn("Reject message frame: invalid principal");
            return null;
        }
    }
}
