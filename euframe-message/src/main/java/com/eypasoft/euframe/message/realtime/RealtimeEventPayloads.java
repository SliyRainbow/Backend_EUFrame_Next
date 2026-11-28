package com.eypasoft.euframe.message.realtime;

import com.eypasoft.euframe.message.chat.adapter.in.web.dto.ChatMessageDTO;
import com.eypasoft.euframe.message.danmaku.application.query.VideoEpisodeDanmakuView;
import com.eypasoft.euframe.message.notification.application.query.NotificationView;

public final class RealtimeEventPayloads {
    private RealtimeEventPayloads() { }

    public record PrivateMessageCreated(ChatMessageDTO message, Long senderId, String clientId) { }
    public record MessageRead(Long senderId, Long messageId) { }
    /** A conversation receipt identifies the reader and highest acknowledged message. */
    public record ConversationRead(Long senderId, Long readerId, Long readThroughId) {
        public ConversationRead {
            if (senderId == null || senderId <= 0 || readerId == null || readerId <= 0 || readThroughId == null || readThroughId <= 0) {
                throw new IllegalArgumentException("A conversation receipt requires positive participant IDs and a read watermark");
            }
        }
    }
    public record DanmakuCreated(Long episodeId, VideoEpisodeDanmakuView danmaku) { }
    public record NotificationCreated(Long userId, NotificationView notification) { }
}
