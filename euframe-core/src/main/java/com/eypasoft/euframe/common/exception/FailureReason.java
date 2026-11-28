package com.eypasoft.euframe.common.exception;

import java.util.Objects;

/** A stable business failure and its HTTP status, shared by use cases, controllers and filters. */
public record FailureReason(int status, String code) {
    public static final FailureReason ACCESS_EXPIRED = new FailureReason(401, "auth.access_expired");
    public static final FailureReason REFRESH_REJECTED = new FailureReason(401, "auth.refresh_rejected");
    public static final FailureReason RATING_RESTRICTED = new FailureReason(403, "content.rating_restricted");
    public static final FailureReason COMMENTS_CLOSED = new FailureReason(403, "interaction.comments_closed");
    public static final FailureReason MODULE_DISABLED = new FailureReason(403, "system.module_disabled");
    public static final FailureReason MAINTENANCE_MODE = new FailureReason(503, "system.maintenance_mode");

    public FailureReason {
        Objects.requireNonNull(code);
        if (status < 400 || status > 599 || !code.matches("[a-z][a-z0-9_.]+")) throw new IllegalArgumentException("Invalid failure reason");
    }

    public static FailureReason forStatus(int status) {
        String key = switch (status) {
            case 401 -> "api.authentication_required";
            case 403 -> "api.forbidden";
            case 404 -> "api.not_found";
            case 405 -> "api.method_not_allowed";
            case 406 -> "api.not_acceptable";
            case 409 -> "api.conflict";
            case 410 -> "api.expired";
            case 413 -> "api.too_large";
            case 415 -> "api.unsupported_media_type";
            case 429 -> "api.rate_limited";
            default -> status >= 500 ? "api.unavailable" : "api.invalid_request";
        };
        return new FailureReason(status, key);
    }
}
