package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.MediaAsset;

import java.time.Instant;
import java.util.Objects;

public interface MediaDeliveryPort {

    AccessGrant issueAccess(MediaAsset asset, Disposition disposition);

    default AccessGrant preview(MediaAsset asset) {
        return issueAccess(asset, Disposition.INLINE);
    }

    default AccessGrant download(MediaAsset asset) {
        return issueAccess(asset, Disposition.ATTACHMENT);
    }

    /** Existing detail/feed projections keep receiving a directly playable preview URL. */
    default String publicUrl(MediaAsset asset) {
        return preview(asset).url();
    }

    enum Disposition {
        INLINE,
        ATTACHMENT
    }

    record AccessGrant(String url, Instant expiresAt) {
        public AccessGrant {
            if (url == null || url.isBlank()) throw new IllegalArgumentException("url must not be blank");
            Objects.requireNonNull(expiresAt, "expiresAt");
        }
    }
}
