package com.eypasoft.euframe.system.service;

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
import java.util.*;

/** AES-256-GCM envelope for credentials entered in the admin console. */
@Component
final class ConfigurationSecretCipher {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final byte[] key;
    private final ObjectMapper mapper;

    ConfigurationSecretCipher(@Value("${app.security.configuration-master-key:}") String configured,
                              Environment environment, ObjectMapper mapper) {
        this.mapper = mapper;
        this.key = loadKey(configured, environment);
    }

    String encrypt(String locationCode, Map<String, String> secrets) {
        if (secrets == null || secrets.isEmpty()) return "";
        try {
            byte[] iv = new byte[12]; RANDOM.nextBytes(iv);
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

    Map<String, String> decrypt(String locationCode, String value) {
        if (value == null || value.isBlank()) return Map.of();
        try {
            if (!value.startsWith("v1.")) throw new IllegalStateException("未知凭据密文版本");
            byte[] payload = Base64.getUrlDecoder().decode(value.substring(3));
            byte[] iv = Arrays.copyOfRange(payload, 0, 12);
            byte[] encrypted = Arrays.copyOfRange(payload, 12, payload.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            cipher.updateAAD(locationCode.getBytes(StandardCharsets.UTF_8));
            return Map.copyOf(mapper.readValue(cipher.doFinal(encrypted), new TypeReference<Map<String, String>>() {}));
        } catch (Exception exception) {
            throw new IllegalStateException("无法解密存储凭据，请检查配置主密钥", exception);
        }
    }

    private static byte[] loadKey(String configured, Environment environment) {
        if (configured != null && !configured.isBlank()) return decode(configured.trim());
        boolean production = Arrays.stream(environment.getActiveProfiles()).anyMatch(p -> p.equals("prod") || p.equals("preview"));
        if (production) throw new IllegalStateException("生产环境必须配置 app.security.configuration-master-key");
        try {
            Path file = Path.of(System.getProperty("user.home"), ".euframe", "configuration-master.key");
            if (Files.exists(file)) return decode(Files.readString(file).trim());
            Files.createDirectories(file.getParent());
            byte[] key = new byte[32]; RANDOM.nextBytes(key);
            Files.writeString(file, Base64.getEncoder().encodeToString(key));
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
