package com.eypasoft.euframe.common.utils;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** {@link Sha256} 单元测试。 */
class Sha256Test {

    private static final String EMPTY_HEX = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final String EMPTY_BASE64_URL = "47DEQpj8HBSa-_TImW-5JCeuQeRkm5NMpJWZG3hSuFU";
    private static final String ABC_HEX = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final String ABC_BASE64_URL = "ungWv48Bz-pBQUDeXa4iI7ADYaOWF3qctBD_YfIAFa0";
    private static final String MULTI_BLOCK_INPUT = "abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq";
    private static final String MULTI_BLOCK_HEX = "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1";

    @Test
    void digestMatchesStandardVectors() {
        byte[] emptyBytes = HexFormat.of().parseHex(EMPTY_HEX);
        byte[] abcBytes = HexFormat.of().parseHex(ABC_HEX);

        assertArrayEquals(emptyBytes, Sha256.digest(new byte[0]));
        assertArrayEquals(emptyBytes, Sha256.digest(""));
        assertArrayEquals(emptyBytes, Sha256.digest("", StandardCharsets.US_ASCII));

        assertArrayEquals(abcBytes, Sha256.digest("abc".getBytes(StandardCharsets.UTF_8)));
        assertArrayEquals(abcBytes, Sha256.digest("abc"));
        assertArrayEquals(abcBytes, Sha256.digest("abc", StandardCharsets.US_ASCII));
    }

    @Test
    void hexMatchesStandardVectors() {
        assertEquals(EMPTY_HEX, Sha256.hex(new byte[0]));
        assertEquals(EMPTY_HEX, Sha256.hex(""));
        assertEquals(EMPTY_HEX, Sha256.hex("", StandardCharsets.US_ASCII));

        assertEquals(ABC_HEX, Sha256.hex("abc".getBytes(StandardCharsets.UTF_8)));
        assertEquals(ABC_HEX, Sha256.hex("abc"));
        assertEquals(ABC_HEX, Sha256.hex("abc", StandardCharsets.US_ASCII));

        assertEquals(MULTI_BLOCK_HEX, Sha256.hex(MULTI_BLOCK_INPUT));
        assertEquals(64, Sha256.hex("abc").length());
    }

    @Test
    void base64UrlMatchesStandardAndRfc7636Vectors() {
        assertEquals(EMPTY_BASE64_URL, Sha256.base64Url(""));
        assertEquals(ABC_BASE64_URL, Sha256.base64Url("abc"));
        assertEquals(ABC_BASE64_URL, Sha256.base64Url("abc", StandardCharsets.US_ASCII));

        // RFC 7636 Appendix B PKCE S256 test vector
        String pkceVerifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
        String expectedChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";
        String actual = Sha256.base64Url(pkceVerifier, StandardCharsets.US_ASCII);
        assertEquals(expectedChallenge, actual);
        assertEquals(43, actual.length());
        assertFalse(actual.contains("="));
    }

    @Test
    void respectsExplicitCharsetForNonAsciiInput() {
        String nonAscii = "café-中文";
        assertArrayEquals(Sha256.digest(nonAscii, StandardCharsets.UTF_8), Sha256.digest(nonAscii));
        assertEquals(Sha256.hex(nonAscii, StandardCharsets.UTF_8), Sha256.hex(nonAscii));
        assertEquals(Sha256.base64Url(nonAscii, StandardCharsets.UTF_8), Sha256.base64Url(nonAscii));

        String utf8Hex = Sha256.hex(nonAscii, StandardCharsets.UTF_8);
        String asciiHex = Sha256.hex(nonAscii, StandardCharsets.US_ASCII);
        assertNotEquals(utf8Hex, asciiHex);
        assertEquals(Sha256.hex(nonAscii.getBytes(StandardCharsets.US_ASCII)), asciiHex);
    }

    @Test
    void rejectsNullArguments() {
        assertThrows(NullPointerException.class, () -> Sha256.digest((byte[]) null));
        assertThrows(NullPointerException.class, () -> Sha256.digest((String) null));
        assertThrows(NullPointerException.class, () -> Sha256.digest(null, StandardCharsets.UTF_8));
        assertThrows(NullPointerException.class, () -> Sha256.digest("abc", null));
        assertThrows(NullPointerException.class, () -> Sha256.hex((byte[]) null));
        assertThrows(NullPointerException.class, () -> Sha256.hex((String) null));
        assertThrows(NullPointerException.class, () -> Sha256.hex("abc", null));
        assertThrows(NullPointerException.class, () -> Sha256.base64Url(null));
        assertThrows(NullPointerException.class, () -> Sha256.base64Url("abc", null));
    }
}
