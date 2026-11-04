package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort.BrowserSession;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The browser's media session: a random value in an HttpOnly cookie. Media gateway links carry a hash
 * of it, so a copied link is useless in any other browser. It says nothing about the viewer — access is
 * decided on every request by the content endpoint.
 *
 * <p>The gateway is another host of the same site, so the cookie is set for the parent domain they share
 * (e.g. {@code eqmemory.cn}), worked out from the site address and the gateway locations in the admin
 * console; without a shared parent domain it stays on the site's host.</p>
 */
@Component
public class MediaSessionCookies {

    public static final String COOKIE_NAME = "euframe_media";
    private static final Duration MAX_AGE = Duration.ofDays(180);

    private final SecureRandom random = new SecureRandom();
    private final boolean secure;
    private final Supplier<Optional<String>> domain;

    @Autowired
    public MediaSessionCookies(
            @Value("${app.security.cookie-secure:false}") boolean secure,
            MediaDeliveryPort delivery
    ) {
        this(secure, delivery::sessionCookieDomain);
    }

    MediaSessionCookies(boolean secure, Supplier<Optional<String>> domain) {
        this.secure = secure;
        this.domain = domain;
    }

    /** The first well-formed session cookie the browser sent, if any. */
    public Optional<BrowserSession> read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return Optional.empty();
        for (Cookie cookie : cookies) {
            if (COOKIE_NAME.equals(cookie.getName()) && BrowserSession.isWellFormed(cookie.getValue())) {
                return Optional.of(new BrowserSession(cookie.getValue()));
            }
        }
        return Optional.empty();
    }

    /** The browser's session; a browser without one gets a new cookie in this response. */
    public BrowserSession ensure(HttpServletRequest request, HttpServletResponse response) {
        Optional<BrowserSession> existing = read(request);
        if (existing.isEmpty()) return issue(response);
        shareWithGateway(existing.get(), response);
        return existing.get();
    }

    /** Share an existing host-only media session with a gateway on the same site's subdomain. */
    public void shareWithGateway(BrowserSession session, HttpServletResponse response) {
        Optional<String> sharedDomain = domain.get();
        if (sharedDomain.isEmpty()) return;
        // Browsers otherwise send both host-only and parent-domain cookies on the site; the
        // gateway deliberately refuses duplicate session cookies. Preserve the session value.
        response.addHeader(HttpHeaders.SET_COOKIE, cookie("").maxAge(Duration.ZERO).build().toString());
        response.addHeader(HttpHeaders.SET_COOKIE,
                cookie(session.value()).domain(sharedDomain.get()).build().toString());
    }

    /** A new session, set as a cookie in this response. */
    public BrowserSession issue(HttpServletResponse response) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        BrowserSession session = new BrowserSession(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes));
        ResponseCookie.ResponseCookieBuilder cookie = cookie(session.value());
        domain.get().ifPresent(cookie::domain);
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.build().toString());
        return session;
    }

    private ResponseCookie.ResponseCookieBuilder cookie(String value) {
        return ResponseCookie.from(COOKIE_NAME, value)
                .httpOnly(true)
                .secure(secure)
                // Lax, not Strict: a visitor arriving from another site must bring it to the first page, or the
                // site would hand out a second session and the links the browser cached would stop matching.
                // Other sites still get nothing: the gateway refuses cross-site use by Fetch Metadata.
                .sameSite("Lax")
                .path("/")
                .maxAge(MAX_AGE);
    }
}
