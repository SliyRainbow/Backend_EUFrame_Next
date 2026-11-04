package com.eypasoft.euframe.message.realtime;

import com.eypasoft.euframe.message.chat.adapter.in.web.dto.ChatMessageDTO;
import com.eypasoft.euframe.message.danmaku.adapter.in.web.dto.VideoEpisodeDanmakuView;
import com.eypasoft.euframe.message.notification.application.query.NotificationView;

import java.util.List;

public final class RealtimeEventPayloads {
    private RealtimeEventPayloads() { }

    public record PrivateMessageCreated(ChatMessageDTO message, Long senderId, String clientId) { }
    public record MessageRead(Long senderId, Long messageId) { }
    /** messageIds remains readable for outbox events written by earlier releases. */
    public record ConversationRead(Long senderId, List<Long> messageIds, Long readerId, Long readThroughId) { }
    public record DanmakuCreated(Long episodeId, VideoEpisodeDanmakuView danmaku) { }
    public record NotificationCreated(Long userId, NotificationView notification) { }
}
