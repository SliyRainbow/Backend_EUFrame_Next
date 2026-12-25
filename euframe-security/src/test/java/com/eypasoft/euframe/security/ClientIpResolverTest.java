package com.eypasoft.euframe.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class ClientIpResolverTest {

    @Test
    void ignoresForwardedHeadersFromUntrustedClient() {
        ClientIpResolver resolver = new ClientIpResolver("127.0.0.1");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("203.0.113.10");
        request.addHeader("X-Forwarded-For", "198.51.100.20");

        assertThat(resolver.resolve(request)).isEqualTo("203.0.113.10");
    }

    @Test
    void acceptsFirstValidAddressFromTrustedProxy() {
        ClientIpResolver resolver = new ClientIpResolver("127.0.0.1");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Forwarded-For", "198.51.100.20, 127.0.0.1");

        assertThat(resolver.resolve(request)).isEqualTo("198.51.100.20");
    }

    @Test
    void ignoresSpoofedLeftmostForwardedIpAndMatchesIpv6LoopbackWithoutDns() {
        ClientIpResolver resolver = new ClientIpResolver("127.0.0.1,::1,10.0.0.0/8");

        MockHttpServletRequest spoofed = new MockHttpServletRequest();
        spoofed.setRemoteAddr("0:0:0:0:0:0:0:1");
        spoofed.addHeader("X-Forwarded-For", "1.2.3.4, 198.51.100.77, 10.12.0.5");
        assertThat(resolver.resolve(spoofed)).isEqualTo("198.51.100.77");

        assertThat(ClientIpResolver.validAddress("dead.beef.cafe.de")).isNull();
    }
}
