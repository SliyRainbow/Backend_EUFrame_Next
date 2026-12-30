package com.eypasoft.euframe.message.chat.application.port.out;

import java.util.Set;

/**
 * 私信私有图片附件校验端口：校验图片资产归属、就绪状态与私有图片策略。
 */
public interface ChatMessageMediaPort {

    /** 单张私信图片的大小上限（15 MB）。 */
    long MAX_IMAGE_BYTES = 15L * 1024 * 1024;

    /** 允许发送的私信图片 MIME 类型。 */
    Set<String> ALLOWED_MIME_TYPES = Set.of("image/jpeg", "image/png", "image/webp");

    ChatMessageMediaPort ALLOW_ALL = (actorId, assetId) -> { };

    /**
     * 校验待发送的私有图片资产：必须存在且为 READY 状态、归属发送者、非公开素材（PRIVATE_IMAGE）、
     * 类型为 JPEG/PNG/WebP 且不超过 15 MB。
     */
    void requireUsablePrivateImage(long actorId, long assetId);
}
