package com.eypasoft.euframe.user.developer.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * OAuth 2.0 PKCE（RFC 7636）{@code S256} 校验值格式与常量时间摘要比对。
 *
 * <p>平台遵循 OAuth 2.1 安全准则，统一要求 {@code S256} 方法，拒绝明文 {@code plain} 降级。</p>
 */
public final class PkceChallenge {

    public static final String METHOD_S256 = "S256";

    private static final Pattern CHALLENGE_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{43,128}$");
    private static final Pattern VERIFIER_PATTERN = Pattern.compile("^[A-Za-z0-9._~-]{43,128}$");

    private PkceChallenge() { }

    public static boolean isValidMethod(String method) {
        return METHOD_S256.equals(method);
    }

    public static boolean isValidChallenge(String codeChallenge) {
        return codeChallenge != null && CHALLENGE_PATTERN.matcher(codeChallenge).matches();
    }

    public static boolean isValidVerifier(String codeVerifier) {
        return codeVerifier != null && VERIFIER_PATTERN.matcher(codeVerifier).matches();
    }

    public static boolean matchesS256(String codeVerifier, String expectedChallenge) {
        if (!isValidVerifier(codeVerifier) || !isValidChallenge(expectedChallenge)) {
            return false;
        }
        String computed = computeS256(codeVerifier);
        return MessageDigest.isEqual(
                computed.getBytes(StandardCharsets.US_ASCII),
                expectedChallenge.getBytes(StandardCharsets.US_ASCII));
    }

    public static String computeS256(String codeVerifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(codeVerifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }
}
