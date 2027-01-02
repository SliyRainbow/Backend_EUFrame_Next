package com.eypasoft.euframe.common.utils;

import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link RandomTokens} unit tests. */
class RandomTokensTest {

    private static final Pattern BASE64_URL_PATTERN = Pattern.compile("^[A-Za-z0-9_-]+$");

    @Test
    void generatesExpectedLengthsAndUrlSafeUnpaddedCharset() {
        String token16 = RandomTokens.base64Url(16);
        String token32 = RandomTokens.base64Url(32);

        assertEquals(22, token16.length());
        assertEquals(43, token32.length());
        assertTrue(BASE64_URL_PATTERN.matcher(token16).matches());
        assertTrue(BASE64_URL_PATTERN.matcher(token32).matches());
        assertFalse(token16.contains("="));
        assertFalse(token32.contains("="));
    }

    @Test
    void generatesUniqueTokens() {
        Set<String> seen = new HashSet<>();
        int samples = 256;
        for (int i = 0; i < samples; i++) {
            String token = RandomTokens.base64Url(32);
            assertEquals(43, token.length());
            assertTrue(BASE64_URL_PATTERN.matcher(token).matches());
            assertTrue(seen.add(token), "Duplicate token generated");
        }
        assertEquals(samples, seen.size());
    }

    @Test
    void supportsCustomSecureRandom() {
        SecureRandom stub = new SecureRandom() {
            @Override
            public void nextBytes(byte[] bytes) {
                for (int i = 0; i < bytes.length; i++) {
                    bytes[i] = (byte) (0xFB + i);
                }
            }
        };

        String token = RandomTokens.base64Url(4, stub);
        byte[] expected = new byte[]{(byte) 0xFB, (byte) 0xFC, (byte) 0xFD, (byte) 0xFE};
        assertEquals(Base64.getUrlEncoder().withoutPadding().encodeToString(expected), token);
        assertTrue(BASE64_URL_PATTERN.matcher(token).matches());
        assertFalse(token.contains("="));
    }

    @Test
    void rejectsNonPositiveByteLength() {
        assertThrows(IllegalArgumentException.class, () -> RandomTokens.base64Url(0));
        assertThrows(IllegalArgumentException.class, () -> RandomTokens.base64Url(-1));
        assertThrows(IllegalArgumentException.class, () -> RandomTokens.base64Url(Integer.MIN_VALUE));

        SecureRandom custom = new SecureRandom();
        assertThrows(IllegalArgumentException.class, () -> RandomTokens.base64Url(0, custom));
        assertThrows(IllegalArgumentException.class, () -> RandomTokens.base64Url(-16, custom));
    }

    @Test
    void rejectsNullSecureRandom() {
        assertThrows(NullPointerException.class, () -> RandomTokens.base64Url(16, null));
    }
}
