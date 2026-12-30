package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.message.chat.application.port.out.ChatMessageMediaPort;
import org.springframework.stereotype.Component;

import java.util.Locale;

/** 在装配层连接私信私有图片端口与媒体资产目录，不引入 message 与 content 间的实现依赖。 */
@Component
public class ChatMessageMediaAdapter implements ChatMessageMediaPort {

    private final MediaAssetReader assets;

    public ChatMessageMediaAdapter(MediaAssetReader assets) {
        this.assets = assets;
    }

    @Override
    public void requireUsablePrivateImage(long actorId, long assetId) {
        MediaAsset asset = assets.findById(assetId).orElse(null);
        if (asset == null || asset.status() != MediaAssetStatus.READY) {
            throw new BusinessException(400, "message.media_invalid", "私信图片不存在或尚未就绪");
        }
        if (asset.ownerId() != actorId) {
            throw new BusinessException(403, "message.media_forbidden", "私信图片不属于当前账号");
        }
        if (asset.publiclyReadable()) {
            throw new BusinessException(400, "message.media_must_be_private", "私信图片必须使用私有图片上传");
        }
        String mime = asset.mimeType() == null ? "" : asset.mimeType().trim().toLowerCase(Locale.ROOT);
        if (asset.kind() != MediaKind.IMAGE || !ALLOWED_MIME_TYPES.contains(mime)) {
            throw new BusinessException(400, "message.media_unsupported_type", "私信图片仅支持 JPEG、PNG 或 WebP 格式");
        }
        if (asset.byteSize() > MAX_IMAGE_BYTES) {
            throw new BusinessException(400, "message.media_too_large", "单张私信图片不能超过 15 MB");
        }
    }
}
