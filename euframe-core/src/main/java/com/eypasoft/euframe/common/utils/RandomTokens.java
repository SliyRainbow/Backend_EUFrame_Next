package com.eypasoft.euframe.common.utils;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;

/** Cryptographically secure random token helpers producing unpadded Base64URL strings. */
public final class RandomTokens {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();

    private RandomTokens() { }

    public static String base64Url(int byteLength) {
        return base64Url(byteLength, RANDOM);
    }

    public static String base64Url(int byteLength, SecureRandom random) {
        if (byteLength <= 0) {
            throw new IllegalArgumentException("byteLength must be positive");
        }
        Objects.requireNonNull(random, "random");
        byte[] bytes = new byte[byteLength];
        random.nextBytes(bytes);
        return URL_ENCODER.encodeToString(bytes);
    }
}
