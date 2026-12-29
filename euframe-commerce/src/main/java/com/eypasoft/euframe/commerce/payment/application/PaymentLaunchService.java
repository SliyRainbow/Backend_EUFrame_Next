package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentLaunchTicketStore;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Issues and redeems short-lived, single-use HTTPS launch tickets for signed Epay POST forms.
 *
 * <p>Mobile apps open the returned launch URL in the system browser; the server atomically consumes
 * the ticket and renders a minimal, strictly escaped HTML page that auto-submits the signed POST
 * form directly to the HTTPS payment provider.</p>
 */
@Service
public class PaymentLaunchService {

    static final Duration DEFAULT_TTL = Duration.ofMinutes(5);
    static final String LAUNCH_PATH_PREFIX = "/api/v1/commerce/payments/launch/";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final PaymentLaunchTicketStore ticketStore;
    private final RuntimeSettingsProvider runtimeSettings;
    private final Duration ticketTtl;

    @Autowired
    public PaymentLaunchService(PaymentLaunchTicketStore ticketStore, RuntimeSettingsProvider runtimeSettings) {
        this(ticketStore, runtimeSettings, DEFAULT_TTL);
    }

    PaymentLaunchService(PaymentLaunchTicketStore ticketStore, RuntimeSettingsProvider runtimeSettings, Duration ticketTtl) {
        this.ticketStore = Objects.requireNonNull(ticketStore, "ticketStore");
        this.runtimeSettings = Objects.requireNonNull(runtimeSettings, "runtimeSettings");
        if (ticketTtl == null || ticketTtl.isZero() || ticketTtl.isNegative()) {
            throw new IllegalArgumentException("ticketTtl must be positive");
        }
        this.ticketTtl = ticketTtl;
    }

    /**
     * Stores a short-lived single-use ticket for {@code form} and returns its absolute launch URL.
     *
     * <p>Returns {@code null} if {@code siteUrl} is blank or {@code form.action()} is not a valid
     * HTTPS destination without userinfo/query/fragment, preserving backward compatibility for local
     * non-HTTPS gateway test fixtures.</p>
     */
    public String issueLaunchUrl(PaymentForm form) {
        if (!isValidHttpsLaunchForm(form)) {
            return null;
        }
        String siteUrl = runtimeSettings.siteUrl();
        if (siteUrl == null || siteUrl.isBlank()) {
            return null;
        }
        String normalizedSiteUrl = siteUrl.trim();
        while (normalizedSiteUrl.endsWith("/")) {
            normalizedSiteUrl = normalizedSiteUrl.substring(0, normalizedSiteUrl.length() - 1);
        }
        String ticket = generateTicket();
        ticketStore.save(ticket, form, ticketTtl);
        return normalizedSiteUrl + LAUNCH_PATH_PREFIX + ticket;
    }

    /**
     * Atomically consumes a launch ticket and verifies that the stored form still has a safe HTTPS
     * POST destination before rendering.
     */
    public Optional<PaymentForm> consumeLaunchForm(String ticket) {
        if (!isWellFormedTicket(ticket)) {
            return Optional.empty();
        }
        return ticketStore.consume(ticket).filter(PaymentLaunchService::isValidHttpsLaunchForm);
    }

    /**
     * Renders an HTML page that auto-submits the signed POST form to Epay.
     *
     * <p>Re-validates {@code form.action()} strictly before rendering and HTML-escapes every attribute
     * value to prevent injection.</p>
     */
    public String renderAutoSubmitHtml(PaymentForm form, String scriptNonce) {
        if (!isValidHttpsLaunchForm(form)) {
            throw new IllegalArgumentException("Payment form action must be a valid HTTPS URL without userinfo, query, or fragment");
        }
        if (scriptNonce == null || !scriptNonce.matches("[A-Za-z0-9_-]{16,128}")) {
            throw new IllegalArgumentException("Invalid CSP script nonce");
        }
        StringBuilder html = new StringBuilder(1024);
        html.append("<!DOCTYPE html>\n")
                .append("<html lang=\"zh-CN\">\n")
                .append("<head>\n")
                .append("  <meta charset=\"UTF-8\">\n")
                .append("  <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">\n")
                .append("  <meta name=\"referrer\" content=\"no-referrer\">\n")
                .append("  <title>正在前往支付...</title>\n")
                .append("</head>\n")
                .append("<body>\n")
                .append("  <p>正在跳转到支付页面，请稍候...</p>\n")
                .append("  <form id=\"epay-launch-form\" method=\"POST\" action=\"")
                .append(escapeHtml(form.action()))
                .append("\">\n");
        for (Map.Entry<String, String> entry : form.fields().entrySet()) {
            html.append("    <input type=\"hidden\" name=\"")
                    .append(escapeHtml(entry.getKey()))
                    .append("\" value=\"")
                    .append(escapeHtml(entry.getValue()))
                    .append("\">\n");
        }
        html.append("    <noscript><button type=\"submit\">继续前往支付</button></noscript>\n")
                .append("  </form>\n")
                .append("  <script nonce=\"")
                .append(scriptNonce)
                .append("\">document.getElementById('epay-launch-form').submit();</script>\n")
                .append("</body>\n")
                .append("</html>\n");
        return html.toString();
    }

    /** Computes the exact HTTPS origin for the {@code form-action} CSP directive. */
    public String formActionOrigin(PaymentForm form) {
        if (!isValidHttpsLaunchForm(form)) {
            throw new IllegalArgumentException("Invalid HTTPS payment form destination");
        }
        URI target = URI.create(form.action());
        String host = target.getHost().toLowerCase(Locale.ROOT);
        int port = target.getPort();
        return port == -1 || port == 443 ? "https://" + host : "https://" + host + ":" + port;
    }

    public String generateNonce() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static boolean isValidHttpsLaunchForm(PaymentForm form) {
        if (form == null || !"POST".equals(form.method()) || form.action() == null || form.action().isBlank()
                || form.fields() == null || form.fields().isEmpty()) {
            return false;
        }
        URI target;
        try {
            target = URI.create(form.action());
        } catch (IllegalArgumentException invalid) {
            return false;
        }
        return "https".equalsIgnoreCase(target.getScheme())
                && target.getHost() != null
                && !target.getHost().isBlank()
                && target.getRawUserInfo() == null
                && target.getUserInfo() == null
                && target.getRawQuery() == null
                && target.getQuery() == null
                && target.getRawFragment() == null
                && target.getFragment() == null;
    }

    static boolean isWellFormedTicket(String ticket) {
        return ticket != null && ticket.matches("[A-Za-z0-9_-]{32,128}");
    }

    static String escapeHtml(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            switch (ch) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(ch);
            }
        }
        return out.toString();
    }

    private static String generateTicket() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
