package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort.Disposition;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * How a media address may be used (Fetch Metadata). A page of the site may embed the file, and for a
 * download navigate to it; the address typed or pasted into a browser, used by another site, or fetched
 * by a tool that sends no browser metadata is refused. Same rule as the media gateway's {@code policy.js}.
 *
 * <p>Only {@code Sec-Fetch-Site} and {@code Sec-Fetch-Dest} are read: a reverse proxy built on Node's fetch (the
 * site's own Nitro proxy) rewrites {@code Sec-Fetch-Mode} to {@code cors}. {@code document} is sent only for
 * top-level navigations, which is all a download needs.</p>
 */
@Component
public class MediaRequestPolicy {

    private static final Set<String> SAME_SITE = Set.of("same-origin", "same-site");
    private static final Set<String> EMBED_DESTINATIONS = Set.of("image", "video", "audio", "track", "empty");

    private final Set<String> siteOrigins;

    public MediaRequestPolicy(@Value("${app.security.allowed-origins:}") List<String> siteOrigins) {
        this.siteOrigins = siteOrigins.stream().map(String::trim).filter(origin -> !origin.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    public boolean allows(HttpServletRequest request, Disposition disposition) {
        String site = request.getHeader("Sec-Fetch-Site");
        if (site == null) {
            // Browsers without Fetch Metadata still name the page that asked; tools usually do not.
            String origin = requestOrigin(request);
            return origin != null && siteOrigins.contains(origin);
        }
        if (!SAME_SITE.contains(site)) return false;
        String destination = request.getHeader("Sec-Fetch-Dest");
        if (disposition == Disposition.ATTACHMENT) return "document".equals(destination);
        return destination != null && EMBED_DESTINATIONS.contains(destination);
    }

    private static String requestOrigin(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        if (origin != null && !"null".equals(origin)) return origin;
        String referer = request.getHeader("Referer");
        if (referer == null) return null;
        try {
            URI uri = URI.create(referer);
            if (uri.getScheme() == null || uri.getRawAuthority() == null) return null;
            return uri.getScheme().toLowerCase(java.util.Locale.ROOT) + "://" + uri.getRawAuthority().toLowerCase(java.util.Locale.ROOT);
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }
}
