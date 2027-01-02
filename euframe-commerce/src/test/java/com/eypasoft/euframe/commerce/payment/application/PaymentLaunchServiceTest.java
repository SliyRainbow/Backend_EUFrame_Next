package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.commerce.payment.adapter.out.InMemoryPaymentLaunchTicketStore;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PaymentLaunchServiceTest {

    private static final Instant START = Instant.parse("2026-10-01T08:00:00Z");

    @Test
    void issuesTicketAndConsumesSingleUseBeforeExpiry() {
        MutableClock clock = new MutableClock(START);
        InMemoryPaymentLaunchTicketStore store = new InMemoryPaymentLaunchTicketStore(clock);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.siteUrl()).thenReturn("https://eqmemory.cn/");
        PaymentLaunchService service = new PaymentLaunchService(store, settings, Duration.ofMinutes(5));

        PaymentForm form = sampleHttpsForm(Map.of("pid", "1001", "out_trade_no", "R20261001", "money", "12.34"));
        String launchUrl = service.issueLaunchUrl(form);

        assertThat(launchUrl).startsWith("https://eqmemory.cn/api/v1/commerce/payments/launch/");
        String ticket = launchUrl.substring(launchUrl.lastIndexOf('/') + 1);
        assertThat(ticket).matches("[A-Za-z0-9_-]{43}");

        // First redemption succeeds
        assertThat(service.consumeLaunchForm(ticket)).contains(form);
        // Second redemption fails (single-use)
        assertThat(service.consumeLaunchForm(ticket)).isEmpty();
    }

    @Test
    void expiredTicketCannotBeConsumed() {
        MutableClock clock = new MutableClock(START);
        InMemoryPaymentLaunchTicketStore store = new InMemoryPaymentLaunchTicketStore(clock);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.siteUrl()).thenReturn("https://eqmemory.cn");
        PaymentLaunchService service = new PaymentLaunchService(store, settings, Duration.ofSeconds(60));

        String launchUrl = service.issueLaunchUrl(sampleHttpsForm(Map.of("pid", "1001")));
        String ticket = launchUrl.substring(launchUrl.lastIndexOf('/') + 1);

        clock.advance(Duration.ofSeconds(60));
        assertThat(service.consumeLaunchForm(ticket)).isEmpty();
    }

    @Test
    void rejectsNonHttpsActionBeforeRenderingAndDoesNotIssueLaunchUrl() {
        InMemoryPaymentLaunchTicketStore store = new InMemoryPaymentLaunchTicketStore(Clock.fixed(START, ZoneOffset.UTC));
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.siteUrl()).thenReturn("https://eqmemory.cn");
        PaymentLaunchService service = new PaymentLaunchService(store, settings, Duration.ofMinutes(5));

        // PaymentForm allows loopback HTTP for local test fixtures, but launch renderer strictly requires HTTPS
        PaymentForm loopbackHttp = new PaymentForm("http://127.0.0.1:8080/api/pay/submit", "POST", Map.of("pid", "1001"));
        assertThat(service.issueLaunchUrl(loopbackHttp)).isNull();
        assertThatThrownBy(() -> service.renderAutoSubmitHtml(loopbackHttp, service.generateNonce()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("HTTPS");
    }

    @Test
    void escapesHtmlSpecialCharactersInRenderedAutoSubmitForm() {
        InMemoryPaymentLaunchTicketStore store = new InMemoryPaymentLaunchTicketStore(Clock.fixed(START, ZoneOffset.UTC));
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.siteUrl()).thenReturn("https://eqmemory.cn");
        PaymentLaunchService service = new PaymentLaunchService(store, settings, Duration.ofMinutes(5));

        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("name", "A & B <script>\"'alert(1)</script>");
        fields.put("bad\"key<1>", "val&'\"<>");
        PaymentForm form = sampleHttpsForm(fields);

        String nonce = service.generateNonce();
        String html = service.renderAutoSubmitHtml(form, nonce);

        assertThat(html)
                .contains("method=\"POST\"")
                .contains("action=\"https://pay.example.com/api/pay/submit\"")
                .contains("name=\"name\" value=\"A &amp; B &lt;script&gt;&quot;&#39;alert(1)&lt;/script&gt;\"")
                .contains("name=\"bad&quot;key&lt;1&gt;\" value=\"val&amp;&#39;&quot;&lt;&gt;\"")
                .contains("<script nonce=\"" + nonce + "\">document.getElementById('epay-launch-form').submit();</script>")
                .doesNotContain("<script>\"'alert(1)</script>");
        assertThat(service.formActionOrigin(form)).isEqualTo("https://pay.example.com");
    }

    @Test
    void escapeHtmlHandlesNullEmptyAndSpecialCharacters() {
        assertThat(PaymentLaunchService.escapeHtml(null)).isEmpty();
        assertThat(PaymentLaunchService.escapeHtml("")).isEmpty();
        assertThat(PaymentLaunchService.escapeHtml("plain-text_123")).isEqualTo("plain-text_123");
        assertThat(PaymentLaunchService.escapeHtml("&<>\"'")).isEqualTo("&amp;&lt;&gt;&quot;&#39;");
    }

    @Test
    void returnTargetsAllowOnlyAllowlistedMobileSchemesAndPreserveWebDefaults() {
        assertThat(PaymentReturnTargets.resolveOrderReturnUrl("https://eqmemory.cn/", 42L, null))
                .isEqualTo("https://eqmemory.cn/market/pay/result?orderId=42");
        assertThat(PaymentReturnTargets.resolveOrderReturnUrl("https://eqmemory.cn", 42L, "   "))
                .isEqualTo("https://eqmemory.cn/market/pay/result?orderId=42");
        assertThat(PaymentReturnTargets.resolveOrderReturnUrl("https://eqmemory.cn", 42L, "eypa://payment/return"))
                .isEqualTo("eypa://payment/return?orderId=42");
        assertThat(PaymentReturnTargets.resolveRechargeReturnUrl("https://eqmemory.cn", "R123", "eypa-dev://payment/return"))
                .isEqualTo("eypa-dev://payment/return?payNo=R123");
        assertThat(PaymentReturnTargets.resolveRechargeReturnUrl("https://eqmemory.cn", "R123", null))
                .isEqualTo("https://eqmemory.cn/account/wallet?payNo=R123");

        for (String invalid : new String[]{
                "https://evil.example.com/payment/return",
                "http://eypa.example.com/payment/return",
                "javascript:alert(1)",
                "eypa://other/return",
                "eypa://payment/other",
                "eypa://user@payment/return",
                "eypa://payment/return?foo=bar",
                "eypa://payment/return#frag",
                "eypa://payment:8080/return"
        }) {
            assertThatThrownBy(() -> PaymentReturnTargets.normalizeMobileReturnTarget(invalid))
                    .as("invalid returnTarget %s", invalid)
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getStatus())
                    .isEqualTo(400);
        }
    }

    private static PaymentForm sampleHttpsForm(Map<String, String> fields) {
        return new PaymentForm("https://pay.example.com/api/pay/submit", "POST", fields);
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void advance(Duration delta) {
            current.updateAndGet(instant -> instant.plus(delta));
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return current.get(); }
    }
}
