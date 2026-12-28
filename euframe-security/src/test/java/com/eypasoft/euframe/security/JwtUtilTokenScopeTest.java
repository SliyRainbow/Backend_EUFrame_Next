package com.eypasoft.euframe.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtUtilTokenScopeTest {

    private JwtUtil jwtUtil;

    @BeforeEach
    void setUp() {
        jwtUtil = new JwtUtil("0123456789abcdef0123456789abcdef", 60_000L, "euframe", "euframe-web");
    }

    @Test
    void accessTokenCarriesStableUserIdVersionAndScope() {
        String token = jwtUtil.generateToken(42L, 7L);
        JwtUtil.VerifiedToken verified = jwtUtil.verifyToken(token);

        assertThat(verified.userId()).isEqualTo(42L);
        assertThat(verified.tokenVersion()).isEqualTo(7L);
        assertThat(verified.scope()).isEqualTo(JwtUtil.ACCESS_SCOPE);
    }

    @Test
    void websocketTicketCannotBeConfusedWithAccessToken() {
        String token = jwtUtil.generateShortLivedTicket(42L, 7L);
        JwtUtil.VerifiedToken verified = jwtUtil.verifyToken(token);

        assertThat(verified.userId()).isEqualTo(42L);
        assertThat(verified.tokenVersion()).isEqualTo(7L);
        assertThat(verified.scope()).isEqualTo(JwtUtil.WEBSOCKET_SCOPE);
    }

    @Test
    void rejectsTokenIssuedForAnotherApplication() {
        JwtUtil foreign = configured("other-issuer", "other-audience");
        String token = foreign.generateToken(42L, 7L);

        assertThatThrownBy(() -> jwtUtil.verifyToken(token)).isInstanceOf(RuntimeException.class);
    }

    private JwtUtil configured(String issuer, String audience) {
        return new JwtUtil("0123456789abcdef0123456789abcdef", 60_000L, issuer, audience);
    }
}
