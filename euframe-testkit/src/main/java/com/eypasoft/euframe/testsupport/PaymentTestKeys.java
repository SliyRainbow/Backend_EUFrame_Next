package com.eypasoft.euframe.testsupport;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

/** Ephemeral, distinct merchant/platform RSA identities for isolated payment protocol tests. */
public final class PaymentTestKeys {
    private static final KeyPair MERCHANT = generate();
    private static final KeyPair PLATFORM = generate();
    public static final String MERCHANT_PRIVATE = Base64.getEncoder().encodeToString(MERCHANT.getPrivate().getEncoded());
    public static final String MERCHANT_PUBLIC = Base64.getEncoder().encodeToString(MERCHANT.getPublic().getEncoded());
    public static final String PLATFORM_PRIVATE = Base64.getEncoder().encodeToString(PLATFORM.getPrivate().getEncoded());
    public static final String PLATFORM_PUBLIC = Base64.getEncoder().encodeToString(PLATFORM.getPublic().getEncoded());
    private PaymentTestKeys() { }
    private static KeyPair generate() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (java.security.GeneralSecurityException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
