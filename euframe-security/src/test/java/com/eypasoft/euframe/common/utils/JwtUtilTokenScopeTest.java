package com.eypasoft.euframe.common.utils;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtUtilTokenScopeTest {

    private JwtUtil jwtUtil;

    @BeforeEach
    void setUp() {
        jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secretKey", "0123456789abcdef0123456789abcdef");
        ReflectionTestUtils.setField(jwtUtil, "expirationTime", 60_000L);
        ReflectionTestUtils.setField(jwtUtil, "issuer", "euframe");
        ReflectionTestUtils.setField(jwtUtil, "audience", "euframe-web");
        jwtUtil.init();
    }

    @Test
    void accessTokenCarriesStableUserIdVersionAndScope() {
        String token = jwtUtil.generateToken(42L, 7L);

        assertThat(jwtUtil.extractUserId(token)).isEqualTo(42L);
        assertThat(jwtUtil.extractTokenVersion(token)).isEqualTo(7L);
        assertThat(jwtUtil.extractScope(token)).isEqualTo(JwtUtil.ACCESS_SCOPE);
    }

    @Test
    void websocketTicketCannotBeConfusedWithAccessToken() {
        String token = jwtUtil.generateShortLivedTicket(42L, 7L);

        assertThat(jwtUtil.extractUserId(token)).isEqualTo(42L);
        assertThat(jwtUtil.extractTokenVersion(token)).isEqualTo(7L);
        assertThat(jwtUtil.extractScope(token)).isEqualTo(JwtUtil.WEBSOCKET_SCOPE);
    }

    @Test
    void rejectsTokenIssuedForAnotherApplication() {
        JwtUtil foreign = configured("other-issuer", "other-audience");
        String token = foreign.generateToken(42L, 7L);

        assertThatThrownBy(() -> jwtUtil.extractUserId(token)).isInstanceOf(RuntimeException.class);
    }

    private JwtUtil configured(String issuer, String audience) {
        JwtUtil configured = new JwtUtil();
        ReflectionTestUtils.setField(configured, "secretKey", "0123456789abcdef0123456789abcdef");
        ReflectionTestUtils.setField(configured, "expirationTime", 60_000L);
        ReflectionTestUtils.setField(configured, "issuer", issuer);
        ReflectionTestUtils.setField(configured, "audience", audience);
        configured.init();
        return configured;
    }
}
