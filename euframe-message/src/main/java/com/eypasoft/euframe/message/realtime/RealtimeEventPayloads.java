package com.eypasoft.euframe.message.realtime;

import com.eypasoft.euframe.message.chat.adapter.in.web.dto.ChatMessageDTO;
import com.eypasoft.euframe.message.danmaku.adapter.in.web.dto.VideoEpisodeDanmakuView;
import com.eypasoft.euframe.message.notification.adapter.in.web.dto.NotificationDTO;

import java.util.List;

public final class RealtimeEventPayloads {
    private RealtimeEventPayloads() { }

    public record PrivateMessageCreated(ChatMessageDTO message, Long senderId, String clientId) { }
    public record MessageRead(Long senderId, Long messageId) { }
    public record ConversationRead(Long senderId, List<Long> messageIds) { }
    public record DanmakuCreated(Long episodeId, VideoEpisodeDanmakuView danmaku) { }
    public record NotificationCreated(Long userId, NotificationDTO notification) { }
}
