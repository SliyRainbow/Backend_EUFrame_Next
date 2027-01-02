package com.eypasoft.euframe.security;

import com.eypasoft.euframe.common.utils.RandomTokens;
import com.eypasoft.euframe.common.utils.Sha256;

/** Generates 256-bit opaque credentials. Only the digest is retained by the application. */
public final class OpaqueCredentials {

    private OpaqueCredentials() { }

    public static String issue(String prefix) {
        return prefix + RandomTokens.base64Url(32);
    }

    public static byte[] digest(String value) {
        return Sha256.digest(value);
    }
}
