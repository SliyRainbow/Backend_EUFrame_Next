package com.eypasoft.euframe.security;

import com.eypasoft.euframe.common.utils.Sha256;

import java.security.SecureRandom;
import java.util.Base64;

/** Generates 256-bit opaque credentials. Only the digest is retained by the application. */
public final class OpaqueCredentials {
    private static final SecureRandom RANDOM = new SecureRandom();

    private OpaqueCredentials() { }

    public static String issue(String prefix) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static byte[] digest(String value) {
        return Sha256.digest(value);
    }
}
