package com.eypasoft.euframe.common.security;

/** Scope of a native local-file ticket. This does not authorize any other API operation. */
public record MediaTicketContext(long assetId, String disposition, Long articleId) {
    public static final String REQUEST_ATTRIBUTE = "euframe.media-ticket";
    public MediaTicketContext {
        if (assetId < 1 || !("inline".equals(disposition) || "attachment".equals(disposition))
                || articleId != null && articleId < 1) throw new IllegalArgumentException("Invalid media ticket scope");
    }
}
