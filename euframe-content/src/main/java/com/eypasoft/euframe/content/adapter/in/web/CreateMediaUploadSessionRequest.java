package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.content.application.port.in.MediaUploadUseCase;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.UploadPurpose;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record CreateMediaUploadSessionRequest(
        @NotNull MediaKind mediaKind,
        @NotBlank @Size(max = 255) String originalFilename,
        @NotBlank @Size(max = 127) String mimeType,
        @Positive long byteSize,
        /** 不传就是作品素材 */
        UploadPurpose purpose
) {
    MediaUploadUseCase.CreateUploadSession toCommand() {
        return new MediaUploadUseCase.CreateUploadSession(mediaKind, originalFilename, mimeType, byteSize, purpose);
    }
}
