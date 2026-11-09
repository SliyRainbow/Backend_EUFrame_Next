package com.eypasoft.euframe.content.domain.model;

import java.util.List;
import java.util.Objects;

/** Resource identities and permissions only; file bytes and storage metadata remain in media_asset. */
public record ContentDownloadSettings(List<Resource> resources, DownloadPolicy ebookPolicy) {
    public ContentDownloadSettings {
        resources = resources == null ? List.of() : List.copyOf(resources);
        ebookPolicy = ebookPolicy == null ? DownloadPolicy.ALLOW : ebookPolicy;
    }

    public record Resource(long assetId, DownloadPolicy policy) {
        public Resource {
            Objects.requireNonNull(policy, "download policy");
        }
    }
}
