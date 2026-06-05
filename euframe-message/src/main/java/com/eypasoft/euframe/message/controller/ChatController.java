package com.eypasoft.euframe.message.controller;

import com.eypasoft.euframe.message.entity.ChatMessage;
import com.eypasoft.euframe.message.repository.ChatMessageRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.security.Principal;

/**
 * STOMP 入口：私信发送 + 已读回执。鉴权由 WebSocketConfig 的 ChannelInterceptor 完成。
 *
 * 客户端 → 服务端 destinations:
 *   /app/private-message  发送私信，body = ChatMessage(receiverId, content)
 *   /app/ack              已读回执，body = messageId 字符串
 *
 * 服务端 → 客户端 user-destinations:
 *   /user/queue/messages  推送新消息（发送方 + 接收方都会收到，便于多端同步）
 *   /user/queue/read      推送已读回执，body = messageId
 */
@Slf4j
@Controller
public class ChatController {

    @Autowired
    private SimpMessagingTemplate messagingTemplate;

    @Autowired
    private ChatMessageRepository chatMessageRepository;

    @MessageMapping("/private-message")
    @Transactional
    public void handlePrivateMessage(ChatMessage message, Principal principal) {
        if (principal == null) {
            log.warn("Reject private-message: missing principal");
            return;
        }
        Long senderId;
        try {
            senderId = Long.parseLong(principal.getName());
        } catch (NumberFormatException e) {
            log.warn("Reject private-message: invalid principal name {}", principal.getName());
            return;
        }
        if (message.getReceiverId() == null || message.getContent() == null || message.getContent().isBlank()) {
            log.debug("Reject private-message: empty receiver/content from sender {}", senderId);
            return;
        }
        // 内容长度上限 5000 字。STOMP 走的是文本帧，超长内容会撑大 DB 行 + 拖慢 broker 转发。
        // 这里的上限要和前端 textarea maxlength 对齐；超出就当作攻击/误用直接丢弃，不抛异常
        // （STOMP @MessageMapping 抛出异常会被 ErrorHandler 包成无意义的 ERROR 帧，体验更差）。
        if (message.getContent().length() > 5000) {
            log.warn("Reject private-message: content length {} > 5000 from sender {}",
                    message.getContent().length(), senderId);
            return;
        }
        // 入库前对内容做 HTML 转义：万一前端某处误用了 v-html / innerHTML 渲染 message.content，
        // 转义后的 &lt; / &gt; 不会被解析成标签，杜绝 XSS 注入。
        // 走"入库时一次性转义"而不是"每次发送时转义"是为了：
        //   1) 历史数据天然安全，不需要前端拼上额外的清洗逻辑
        //   2) 后续多端同步、客服查询时拿到的也是已转义文本，单一来源不易出错
        message.setContent(com.eypasoft.euframe.common.utils.HtmlEscapeUtil.escape(message.getContent()));

        // 客户端可能携带的临时 clientId（乐观 UI 用），先暂存——save() 会清掉非持久字段。
        final String clientId = message.getClientId();

        message.setId(null); // 客户端如果传了 id 强制丢弃，避免覆盖已有记录
        message.setSenderId(senderId);
        message.setType(1);
        message.setStatus(1); // 1 = DELIVERED；客户端 ack 后再升到 2 = READ
        ChatMessage saved = chatMessageRepository.save(message);

        // 把推送延迟到事务提交之后再发：
        //
        // 关键的 race —— 当前方法在 @Transactional 内部，DB 行只有在方法返回后才会被
        // commit。如果在事务里直接 convertAndSendToUser，STOMP 帧会立刻经 RabbitMQ relay
        // 派发到对方客户端；对方进入会话窗口时会立即对消息 ack，ack 帧到达后端时启动
        // 一个全新的 @Transactional 方法（handleAck），里面那条 UPDATE 在 READ COMMITTED
        // 隔离级别下看不到原 INSERT —— markMessageAsRead 返回 0，已读回执被静默吞掉。
        // 用户观察到的"对话几轮后已读卡死、退出再进就修好"正是这个 race；退出再进走的是
        // markConversationAsRead 的批量路径，那时原 INSERT 早已 commit，所以恢复正常。
        //
        // 把推送移到 afterCommit 后，对方拿到帧时数据库行已经存在，ack 的 UPDATE 必中。
        final ChatMessage forBroadcast = saved;
        final Long senderIdFinal = senderId;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    broadcastNewMessage(forBroadcast, senderIdFinal, clientId);
                }
            });
        } else {
            // 兜底（理论上不会走到，因为方法本身带 @Transactional）：直接发出。
            broadcastNewMessage(forBroadcast, senderIdFinal, clientId);
        }
    }

    /**
     * 把刚入库的私信通过 STOMP 推送给对方与发送方自己。
     * 推送给原发送方时把 clientId 原样回带，让前端把"pending 占位"换成真实记录。
     */
    private void broadcastNewMessage(ChatMessage saved, Long senderId, String clientId) {
        // 推送给对方（不带 clientId，对方根本不需要知道）
        saved.setClientId(null);
        messagingTemplate.convertAndSendToUser(
                String.valueOf(saved.getReceiverId()),
                "/queue/messages",
                saved
        );
        // 同时推送给发送方自己（多端同步 + 让 UI 立刻把 pending 占位换成真实记录）。
        saved.setClientId(clientId);
        messagingTemplate.convertAndSendToUser(
                String.valueOf(senderId),
                "/queue/messages",
                saved
        );
    }

    @MessageMapping("/ack")
    @Transactional
    public void handleAck(String messageIdStr, Principal principal) {
        if (principal == null) return;
        Long currentUserId;
        try {
            currentUserId = Long.parseLong(principal.getName());
        } catch (NumberFormatException e) {
            return;
        }

        Long messageId;
        try {
            messageId = Long.parseLong(messageIdStr.trim());
        } catch (NumberFormatException e) {
            log.debug("Reject ack: invalid messageId '{}'", messageIdStr);
            return;
        }

        // 仓储层 update 内含 receiverId 校验，只有真正的接收方才能把它标已读。
        int updated = chatMessageRepository.markMessageAsRead(messageId, currentUserId);
        if (updated == 0) return;

        ChatMessage msg = chatMessageRepository.findById(messageId).orElse(null);
        if (msg == null) return;

        // 与 handlePrivateMessage 同样的考虑：推送延后到事务提交之后再发。
        // 这里 UPDATE 已经执行，A 拿到回执后通常只刷新自己的 UI（不查 DB），
        // 但在多端同步场景下另一端可能基于"已读"做 DB 查询，提前 commit 让那条路径
        // 也能稳定看到 status=2，避免极少数情况下"读了又变回未读"。
        final Long senderIdFinal = msg.getSenderId();
        final Long messageIdFinal = msg.getId();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    messagingTemplate.convertAndSendToUser(
                            String.valueOf(senderIdFinal),
                            "/queue/read",
                            messageIdFinal
                    );
                }
            });
        } else {
            messagingTemplate.convertAndSendToUser(
                    String.valueOf(senderIdFinal),
                    "/queue/read",
                    messageIdFinal
            );
        }
    }
}
