package com.eypasoft.euframe.message.controller;

import com.eypasoft.euframe.common.dto.DanmakuDTO;
import com.eypasoft.euframe.message.service.SocketStatsService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.stereotype.Controller;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;
import org.springframework.web.socket.messaging.SessionSubscribeEvent;
import org.springframework.web.socket.messaging.SessionUnsubscribeEvent;

import java.security.Principal;
import java.util.Map;

@Slf4j
@Controller
public class VideoDanmakuController {

    @Autowired
    private SimpMessagingTemplate messagingTemplate;
    @Autowired
    private RabbitTemplate rabbitTemplate;
    @Autowired
    private SocketStatsService socketStatsService;

    @MessageMapping("/video.send.{resourceId}")
    public void handleSendDanmaku(@DestinationVariable Long resourceId, DanmakuDTO dto, Principal principal) {
        if (principal != null) {
            try {
                dto.setUserId(Long.parseLong(principal.getName()));
            } catch (NumberFormatException e) {
                log.error("Parse userId error: {}", principal.getName());
            }
        }
        dto.setResourceId(resourceId);
        // 弹幕文本入广播 / 入队前做 HTML 转义，杜绝前端渲染时被解析成标签。
        // Artplayer 默认走 {{ text }}，但插件 / 自定义渲染随时可能走 v-html，这里兜底。
        if (dto.getText() != null) {
            dto.setText(com.eypasoft.euframe.common.utils.HtmlEscapeUtil.escape(dto.getText()));
        }
        messagingTemplate.convertAndSend("/topic/video." + resourceId, dto);
        rabbitTemplate.convertAndSend("danmaku.exchange", "danmaku.save", dto);
    }

    @EventListener
    public void handleSubscribe(SessionSubscribeEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        String dest = accessor.getDestination();
        String sid = accessor.getSessionId();
        String subId = accessor.getSubscriptionId();

        if (dest == null || subId == null) return;
        if (dest.startsWith("/topic/video.") && !dest.contains(".stats.")) {
            String rid = dest.substring("/topic/video.".length());
            // 已登录：用 userId 当 uid（同账号多端 / 多次刷新都算同一个观众）。
            // 未登录：用前端 deviceId 兜底；最后还没有再 fallback 到 sid（仅作健壮性兜底）。
            //
            // 历史坑：之前直接用 accessor.getUser().getName()——但 Filter 注入的 principal 是 User 对象，
            // Authentication#getName() 在非 UserDetails 时会调 principal.toString()，
            // 把整个 Lombok @Data 字符串（含 password）写进 redis。修复后稳定且安全。
            String uid = resolveUid(accessor);

            socketStatsService.handleJoin(rid, sid, subId, uid);
            broadcastCount(rid);
        }
        if (dest.startsWith("/topic/video.stats.")) {
            String rid = dest.substring("/topic/video.stats.".length());
            new Thread(() -> {
                try { Thread.sleep(100); } catch (InterruptedException e) {}
                broadcastCount(rid);
            }).start();
        }
    }

    @EventListener
    public void handleUnsubscribe(SessionUnsubscribeEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        String sid = accessor.getSessionId();
        String subId = accessor.getSubscriptionId();

        if (sid != null && subId != null) {
            String rid = socketStatsService.handleLeave(sid, subId);
            if (rid != null) broadcastCount(rid);
        }
    }

    @EventListener
    public void handleDisconnect(SessionDisconnectEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        // 一次断连可能影响多个房间（用户在不同 tab 看不同视频）；逐个 broadcast
        java.util.Set<String> rooms = socketStatsService.handleDisconnect(accessor.getSessionId());
        for (String rid : rooms) {
            broadcastCount(rid);
        }
    }

    private void broadcastCount(String rid) {
        int count = socketStatsService.getOnlineCount(rid);
        messagingTemplate.convertAndSend("/topic/video.stats." + rid, Map.of("watching", count));
    }

    /**
     * 解析当前订阅者的 uid。
     *
     * 优先级：
     *   1. 已登录：principal.getName() —— 由 WebSocketConfig.preSend 在 CONNECT 时设置成 userId 字符串
     *   2. 未登录：session attributes 里的 device-id —— 由 WebSocketConfig.preSend 从 CONNECT 帧
     *      的 x-device-id 头复制过去（CONNECT 之后的帧拿不到 nativeHeaders）
     *   3. 兜底：sid（每次重连都不同——会引入幽灵观众，仅作健壮性兜底）
     *
     * 关键：principal 由 WebSocketConfig.preSend 控制设置，**只可能是 lambda Principal 或 null**。
     * 直接 getName() 拿 userId 字符串。**不要**用 instanceof 检查 User —— 那是 SecurityContext 的玩法，
     * STOMP 这边的 principal 是另一套对象。
     */
    private String resolveUid(StompHeaderAccessor accessor) {
        Principal principal = accessor.getUser();
        if (principal != null && principal.getName() != null && !principal.getName().isBlank()) {
            return "u:" + principal.getName();
        }
        java.util.Map<String, Object> attrs = accessor.getSessionAttributes();
        if (attrs != null) {
            Object deviceId = attrs.get("device-id");
            if (deviceId instanceof String d && !d.isBlank()) {
                return "d:" + d;
            }
        }
        return "s:" + accessor.getSessionId();
    }
}
