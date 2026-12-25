package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.MediaAsset;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

public interface MediaDeliveryPort {

    /**
     * The URL pages, feeds and cached views carry. It is never bound to one browser: for assets
     * delivered through the media gateway it is the site's own content endpoint, which checks the
     * viewer on every request and only then hands out a {@link #gatewayLink browser-bound link}.
     */
    AccessGrant preview(MediaAsset asset);

    /** Direct remote access after authorization. Empty means local storage, never a network proxy fallback. */
    Optional<AccessGrant> directRead(MediaAsset asset, Disposition disposition);

    /** Whether browsers get this asset's bytes from the media gateway rather than through the site. */
    boolean deliversThroughGateway(MediaAsset asset);

    /**
     * A gateway link usable only by the browser holding {@code session}: inline for embedding,
     * attachment for a download. Callers authorize the viewer first; only for gateway assets.
     * {@code exposure} decides how long an inline link may live.
     */
    AccessGrant gatewayLink(MediaAsset asset, Disposition disposition, BrowserSession session, Exposure exposure);

    /**
     * 面向已认证开放 API 客户端（OAuth 2.0 / PAT）或无法共享站点父域 Cookie 的受控站点源签发短效网关直连许可。
     */
    default AccessGrant openGatewayLink(MediaAsset asset, Disposition disposition) {
        throw new UnsupportedOperationException("Open gateway delivery is not supported by this adapter");
    }

    /**
     * The parent domain the browser's media session cookie is set for, so that gateways on another host
     * of the site receive it (site eqmemory.cn, gateway file.eqmemory.cn: eqmemory.cn). Derived from the
     * site address and the gateway locations configured in the admin console; empty while every gateway
     * is reached through the site's own path (the local /media proxy) or none is configured.
     */
    Optional<String> sessionCookieDomain();

    default String publicUrl(MediaAsset asset) {
        return preview(asset).url();
    }

    enum Disposition {
        INLINE,
        ATTACHMENT
    }

    /** Who may see an asset, which decides how long its gateway links may live. */
    enum Exposure {
        /**
         * Anyone may see it: a published general-audience work or public material. Its links live for hours,
         * so a browser fetches each file about once an hour instead of every few minutes.
         */
        PUBLIC,
        /** Only some viewers: drafts and rated works. Short links, so an expired pass or an unpublished work stops working soon. */
        RESTRICTED
    }

    record AccessGrant(String url, Instant expiresAt) {
        @Override public String toString() { return "AccessGrant[expiresAt=" + expiresAt + "]"; }
        public AccessGrant {
            if (url == null || url.isBlank()) throw new IllegalArgumentException("url must not be blank");
            Objects.requireNonNull(expiresAt, "expiresAt");
        }
    }

    /** One browser, identified by its media session cookie: 32 random bytes in base64url. */
    record BrowserSession(String value) {
        private static final Pattern VALUE = Pattern.compile("[A-Za-z0-9_-]{43}");

        public BrowserSession {
            if (value == null || !VALUE.matcher(value).matches()) {
                throw new IllegalArgumentException("a browser session is 32 random bytes in base64url");
            }
        }

        public static boolean isWellFormed(String value) {
            return value != null && VALUE.matcher(value).matches();
        }
    }
}
