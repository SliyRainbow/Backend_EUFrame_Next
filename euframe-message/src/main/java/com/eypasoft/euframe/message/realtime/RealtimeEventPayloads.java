package com.eypasoft.euframe.message.realtime;

import com.eypasoft.euframe.message.chat.application.query.ChatMessageView;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeDanmakuView;
import com.eypasoft.euframe.message.notification.application.query.NotificationView;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import java.time.Instant;

/**
 * 实时事件总线载荷定义：面向应用层查询视图构建，不反向耦合入站 Web DTO。
 */
public final class RealtimeEventPayloads {
    private RealtimeEventPayloads() { }

    public record PrivateMessagePayload(
            @JsonSerialize(using = ToStringSerializer.class) Long id,
            @JsonSerialize(using = ToStringSerializer.class) Long senderId,
            @JsonSerialize(using = ToStringSerializer.class) Long receiverId,
            String content,
            Integer type,
            Integer status,
            Instant createdAt,
            String clientId,
            @JsonSerialize(using = ToStringSerializer.class) Long mediaAssetId,
            Instant recalledAt
    ) {
        public static PrivateMessagePayload from(ChatMessageView message) {
            return new PrivateMessagePayload(
                    message.id(),
                    message.senderId(),
                    message.receiverId(),
                    message.content(),
                    message.type(),
                    message.status(),
                    message.createdAt(),
                    null,
                    message.mediaAssetId(),
                    message.recalledAt()
            );
        }

        public PrivateMessagePayload withClientId(String senderClientId) {
            return new PrivateMessagePayload(
                    id, senderId, receiverId, content, type, status, createdAt, senderClientId, mediaAssetId, recalledAt
            );
        }
    }

    public record PrivateMessageCreated(PrivateMessagePayload message, Long senderId, String clientId) { }
    public record PrivateMessageRecalled(PrivateMessagePayload message) { }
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
