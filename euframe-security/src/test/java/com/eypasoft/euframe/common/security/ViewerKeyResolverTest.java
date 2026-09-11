package com.eypasoft.euframe.common.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class ViewerKeyResolverTest {

    private final ViewerKeyResolver resolver = new ViewerKeyResolver(new ClientIpResolver("127.0.0.1"));

    @Test
    void prefersAccountIdOverClientAddress() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("198.51.100.20");

        assertThat(resolver.resolve(42L, request)).isEqualTo("u42");
    }

    /** 非正数的 userId 视为未登录，退回按客户端地址计算。 */
    @Test
    void treatsNonPositiveAccountIdAsGuest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("198.51.100.20");

        assertThat(resolver.resolve(0L, request)).startsWith("ip:");
    }

    @Test
    void hashesGuestAddressInsteadOfStoringItInClear() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("198.51.100.20");

        String key = resolver.resolve(null, request);

        assertThat(key).startsWith("ip:").doesNotContain("198.51.100.20");
        assertThat(key).hasSize("ip:".length() + 32);
    }

    @Test
    void producesStableKeyForSameGuestAddress() {
        assertThat(resolver.resolve(null, requestFrom("198.51.100.20", null)))
                .isEqualTo(resolver.resolve(null, requestFrom("198.51.100.20", null)));
    }

    @Test
    void producesDifferentKeysForDifferentGuestAddresses() {
        assertThat(resolver.resolve(null, requestFrom("198.51.100.20", null)))
                .isNotEqualTo(resolver.resolve(null, requestFrom("198.51.100.21", null)));
    }

    /**
     * 核心回归：非可信来源伪造 X-Forwarded-For 不得改变 key。
     *
     * <p>否则匿名客户端每次换一个伪造值就能得到全新的去重 key，浏览量可被刷到任意值。</p>
     */
    @Test
    void ignoresSpoofedForwardedHeaderFromUntrustedClient() {
        String first = resolver.resolve(null, requestFrom("198.51.100.20", "203.0.113.7"));
        String second = resolver.resolve(null, requestFrom("198.51.100.20", "203.0.113.8"));

        assertThat(first).isEqualTo(second);
    }

    /** 请求确实来自可信代理时，转发头生效，不同真实客户端得到不同 key。 */
    @Test
    void honoursForwardedHeaderFromTrustedProxy() {
        String first = resolver.resolve(null, requestFrom("127.0.0.1", "203.0.113.7"));
        String second = resolver.resolve(null, requestFrom("127.0.0.1", "203.0.113.8"));

        assertThat(first).isNotEqualTo(second);
    }

    /** 无法确定客户端地址时返回 null，调用方据此跳过计数，而不是让所有人共用一个 key。 */
    @Test
    void returnsNullWhenClientAddressIsUnknown() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("");

        assertThat(resolver.resolve(null, request)).isNull();
        assertThat(resolver.resolve(null, (jakarta.servlet.http.HttpServletRequest) null)).isNull();
    }

    private static MockHttpServletRequest requestFrom(String remoteAddress, String forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(remoteAddress);
        if (forwardedFor != null) request.addHeader("X-Forwarded-For", forwardedFor);
        return request;
    }
}
