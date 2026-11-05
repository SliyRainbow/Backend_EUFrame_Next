package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.UploadCategory;
import com.eypasoft.euframe.common.model.UploadPolicy;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.UploadPurpose;
import org.springframework.stereotype.Component;

@Component
public class MediaUploadPolicyValidator {
    private final RuntimeSettingsProvider settings;

    public MediaUploadPolicyValidator(RuntimeSettingsProvider settings) {
        this.settings = settings;
    }

    public void validate(MediaUploadSessionPort.SessionView session) {
        UploadCategory.Format format = validate(session.mediaKind(), session.purpose(),
                session.originalFilename(), session.expectedSize());
        if (!format.mimeTypes().contains(session.expectedMimeType())) {
            throw new BusinessException(400, "upload.mime_mismatch", "文件格式与上传会话声明不一致");
        }
    }

    public UploadCategory.Format validate(MediaKind kind, UploadPurpose purpose, String filename, long byteSize) {
        if (kind == null) throw new BusinessException(400, "upload.kind_required", "缺少媒体类型");
        UploadCategory category;
        if (purpose != null && purpose.siteImage()) {
            if (kind != MediaKind.IMAGE) throw new BusinessException(400, "upload.image_required", "这里只能上传图片");
            category = UploadCategory.SITE_IMAGE;
        } else {
            category = MediaUploadCategories.of(kind)
                    .orElseThrow(() -> new BusinessException(400, "upload.kind_unsupported", "当前上传接口暂不支持该媒体类型"));
        }
        UploadPolicy.Rule rule = settings.uploadPolicy().rule(category);
        if (rule.closed()) throw new BusinessException(400, "upload.category_closed", "站点暂未开放这类文件的上传", category.key());
        String extension = UploadCategory.extensionOf(filename);
        if (!rule.allows(extension)) {
            if (extension.isEmpty()) {
                throw new BusinessException(400, "upload.extension_required", "文件缺少扩展名，这里可以上传：" + String.join("、", rule.extensions()),
                        String.join(", ", rule.extensions()));
            }
            throw new BusinessException(400, "upload.extension_disabled", "不支持上传 ." + extension + " 文件，这里可以上传：" + String.join("、", rule.extensions()),
                    extension, String.join(", ", rule.extensions()));
        }
        if (byteSize <= 0) throw new BusinessException(400, "upload.size_invalid", "文件大小无效");
        if (byteSize > rule.maxBytes()) {
            throw new BusinessException(400, "upload.size_exceeded", "文件超过 " + UploadCategory.sizeLabel(rule.maxBytes()) + " 的上限",
                    UploadCategory.sizeLabel(rule.maxBytes()));
        }
        return category.format(extension)
                .orElseThrow(() -> new BusinessException(400, "upload.format_unsupported", "当前上传接口暂不支持该文件格式"));
    }
}
