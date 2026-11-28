package com.eypasoft.euframe.common.utils;

import java.io.ByteArrayOutputStream;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/** Parses RSA PEM or base64 key material without retaining it in logs or global caches. */
public final class RsaKeyMaterial {
    private static final byte[] ALGORITHM = java.util.HexFormat.of().parseHex("300d06092a864886f70d0101010500");
    private RsaKeyMaterial() { }

    public static PrivateKey privateKey(String value) {
        try {
            byte[] der = decode(value);
            if (value.contains("BEGIN RSA PRIVATE KEY")) {
                der = tagged(0x30, concat(new byte[]{2, 1, 0}, ALGORITHM, tagged(4, der)));
            }
            PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
            requireSize((RSAKey) key);
            return key;
        } catch (Exception invalid) {
            throw new IllegalArgumentException("Invalid RSA private key");
        }
    }

    public static PublicKey publicKey(String value) {
        try {
            byte[] der = decode(value);
            if (value.contains("BEGIN RSA PUBLIC KEY")) {
                der = tagged(0x30, concat(ALGORITHM, tagged(3, concat(new byte[]{0}, der))));
            }
            PublicKey key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
            requireSize((RSAKey) key);
            return key;
        } catch (Exception invalid) {
            throw new IllegalArgumentException("Invalid RSA public key");
        }
    }

    private static byte[] decode(String value) {
        if (value == null || value.isBlank() || value.length() > 16_384) throw new IllegalArgumentException("Invalid RSA key");
        return Base64.getDecoder().decode(value.replaceAll("-----[A-Z ]+-----", "").replaceAll("\s+", ""));
    }

    private static void requireSize(RSAKey key) {
        int bits = key.getModulus().bitLength();
        if (bits < 2048 || bits > 8192) throw new IllegalArgumentException("RSA key must be 2048 to 8192 bits");
    }

    private static byte[] concat(byte[]... chunks) {
        var output = new ByteArrayOutputStream();
        for (byte[] chunk : chunks) output.writeBytes(chunk);
        return output.toByteArray();
    }

    private static byte[] tagged(int tag, byte[] value) {
        var output = new ByteArrayOutputStream();
        output.write(tag);
        if (value.length < 128) output.write(value.length);
        else {
            int bytes = (32 - Integer.numberOfLeadingZeros(value.length) + 7) / 8;
            output.write(0x80 | bytes);
            for (int shift = (bytes - 1) * 8; shift >= 0; shift -= 8) output.write(value.length >> shift);
        }
        output.writeBytes(value);
        return output.toByteArray();
    }
}
