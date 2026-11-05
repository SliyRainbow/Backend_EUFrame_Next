package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.model.UploadCategory;
import com.eypasoft.euframe.content.domain.model.MediaKind;

import java.util.Optional;

/** 媒体类型对应的上传类别；没有上传入口的「其他」返回空。 */
final class MediaUploadCategories {
    private MediaUploadCategories() {
    }

    static Optional<UploadCategory> of(MediaKind kind) {
        if (kind == null) return Optional.empty();
        return switch (kind) {
            case IMAGE -> Optional.of(UploadCategory.IMAGE);
            case VIDEO -> Optional.of(UploadCategory.VIDEO);
            case AUDIO -> Optional.of(UploadCategory.AUDIO);
            case SUBTITLE -> Optional.of(UploadCategory.SUBTITLE);
            case LYRICS -> Optional.of(UploadCategory.LYRICS);
            case ARCHIVE -> Optional.of(UploadCategory.ARCHIVE);
            case DOCUMENT -> Optional.of(UploadCategory.DOCUMENT);
            case OTHER -> Optional.empty();
        };
    }

    /** 支持清单的 MIME 校验；管理员当前限制由 MediaUploadPolicyValidator 独立核对。 */
    static boolean supportsMimeType(MediaKind kind, String mimeType) {
        return of(kind).map(category -> category.supportsMimeType(mimeType)).orElse(false);
    }
}
