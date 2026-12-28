package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.service.SecretCipher;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** AES-256-GCM envelope for credentials entered in the admin console, and for other modules through {@link SecretCipher}. */
@Component
final class ConfigurationSecretCipher implements SecretCipher {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final byte[] key;
    private final byte[] previousKey;
    private final ObjectMapper mapper;

    ConfigurationSecretCipher(@Value("${app.security.configuration-master-key:}") String configured,
                              Environment environment, ObjectMapper mapper) {
        this.mapper = mapper;
        this.key = loadKey(configured, environment);
        String previous = environment.getProperty("app.security.configuration-previous-master-key", "");
        this.previousKey = previous.isBlank() ? null : decode(previous.trim());
    }

    @Override
    public String encrypt(String locationCode, Map<String, String> secrets) {
        if (secrets == null || secrets.isEmpty()) return "";
        try {
            byte[] iv = new byte[12];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            cipher.updateAAD(locationCode.getBytes(StandardCharsets.UTF_8));
            byte[] encrypted = cipher.doFinal(mapper.writeValueAsBytes(secrets));
            byte[] payload = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, payload, 0, iv.length);
            System.arraycopy(encrypted, 0, payload, iv.length, encrypted.length);
            return "v1." + Base64.getUrlEncoder().withoutPadding().encodeToString(payload);
        } catch (Exception exception) {
            throw new IllegalStateException("无法加密存储凭据", exception);
        }
    }

    @Override
    public Map<String, String> decrypt(String locationCode, String value) {
        if (value == null || value.isBlank()) return Map.of();
        try {
            return decryptWith(key, locationCode, value);
        } catch (IllegalStateException failure) {
            if (previousKey == null) throw failure;
            return decryptWith(previousKey, locationCode, value);
        }
    }

    @Override
    public boolean rotationConfigured() { return previousKey != null; }

    @Override
    public String reencryptIfRequired(String purpose, String encrypted) {
        if (encrypted == null || encrypted.isBlank()) return encrypted;
        try {
            decryptWith(key, purpose, encrypted);
            return encrypted;
        } catch (IllegalStateException failure) {
            if (previousKey == null) throw failure;
            return encrypt(purpose, decryptWith(previousKey, purpose, encrypted));
        }
    }

    private Map<String, String> decryptWith(byte[] decryptionKey, String locationCode, String value) {
        try {
            if (!value.startsWith("v1.")) throw new IllegalStateException("未知凭据密文版本");
            byte[] payload = Base64.getUrlDecoder().decode(value.substring(3));
            byte[] iv = Arrays.copyOfRange(payload, 0, 12);
            byte[] encrypted = Arrays.copyOfRange(payload, 12, payload.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(decryptionKey, "AES"), new GCMParameterSpec(128, iv));
            cipher.updateAAD(locationCode.getBytes(StandardCharsets.UTF_8));
            return Map.copyOf(mapper.readValue(cipher.doFinal(encrypted), new TypeReference<Map<String, String>>() {}));
        } catch (Exception exception) {
            throw new IllegalStateException("无法解密存储凭据，请检查配置主密钥", exception);
        }
    }

    private static byte[] loadKey(String configured, Environment environment) {
        if (configured != null && !configured.isBlank()) return decode(configured.trim());
        boolean development = List.of(environment.getActiveProfiles()).contains("dev");
        if (!development) throw new IllegalStateException("非 dev 环境必须配置 app.security.configuration-master-key");
        try {
            Path file = Path.of(System.getProperty("user.home"), ".euframe", "configuration-master.key");
            if (Files.exists(file)) return decode(Files.readString(file).trim());
            Files.createDirectories(file.getParent());
            byte[] key = new byte[32];
            RANDOM.nextBytes(key);
            try {
                Files.writeString(file, Base64.getEncoder().encodeToString(key), java.nio.file.StandardOpenOption.CREATE_NEW);
                if (Files.getFileStore(file).supportsFileAttributeView("posix")) {
                    Files.setPosixFilePermissions(file, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
                }
            } catch (java.nio.file.FileAlreadyExistsException race) {
                return decode(Files.readString(file).trim());
            }
            return key;
        } catch (Exception exception) {
            throw new IllegalStateException("无法加载开发环境配置主密钥", exception);
        }
    }

    private static byte[] decode(String value) {
        byte[] decoded = Base64.getDecoder().decode(value);
        if (decoded.length != 32) throw new IllegalStateException("配置主密钥必须是 32 字节的 Base64");
        return decoded;
    }
}
