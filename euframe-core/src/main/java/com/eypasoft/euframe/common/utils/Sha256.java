package com.eypasoft.euframe.common.utils;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;

/** Stateless SHA-256 digest helpers producing raw bytes, lowercase hex, or unpadded Base64URL strings. */
public final class Sha256 {

    private static final HexFormat HEX = HexFormat.of();
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();

    private Sha256() { }

    public static byte[] digest(byte[] input) {
        Objects.requireNonNull(input, "input");
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    public static byte[] digest(String input) {
        return digest(input, StandardCharsets.UTF_8);
    }

    public static byte[] digest(String input, Charset charset) {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(charset, "charset");
        return digest(input.getBytes(charset));
    }

    public static String hex(byte[] input) {
        return HEX.formatHex(digest(input));
    }

    public static String hex(String input) {
        return hex(input, StandardCharsets.UTF_8);
    }

    public static String hex(String input, Charset charset) {
        return HEX.formatHex(digest(input, charset));
    }

    public static String base64Url(String input) {
        return base64Url(input, StandardCharsets.UTF_8);
    }

    public static String base64Url(String input, Charset charset) {
        return BASE64_URL.encodeToString(digest(input, charset));
    }
}
