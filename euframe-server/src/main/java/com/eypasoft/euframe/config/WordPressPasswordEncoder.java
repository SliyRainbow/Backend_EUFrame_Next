package com.eypasoft.euframe.config;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.security.crypto.bcrypt.BCrypt;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 兼容 WordPress 历史密码的编码器（数据从 WP+Zibll 迁移而来）。
 *
 * 校验时按存储哈希的前缀分派：
 *   - "$wp$"        WordPress 6.8+ 的 bcrypt：'$wp' + bcrypt(base64(hmac_sha384(trim(pwd),"wp-sha384")))
 *   - "$P$" / "$H$" phpass 可移植哈希（WP 6.8 之前的默认）
 *   - "$2a/$2b/$2y" 原生 bcrypt（本系统注册/改密后写入的格式）
 *   - 其余（<=32）  历史 md5（防御性兜底，迁移数据里其实没有）
 *
 * 新密码（encode）一律写成本系统原生 bcrypt（$2a$），登录校验通过后可由上层择机改写为新格式。
 */
public class WordPressPasswordEncoder implements PasswordEncoder {

    private static final Logger log = LoggerFactory.getLogger(WordPressPasswordEncoder.class);

    private static final String ITOA64 =
            "./0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private static final String WP_HMAC_KEY = "wp-sha384";

    private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder();

    @Override
    public String encode(CharSequence rawPassword) {
        return bcrypt.encode(rawPassword);
    }

    @Override
    public boolean matches(CharSequence rawPassword, String encoded) {
        if (rawPassword == null || encoded == null || encoded.isEmpty()) {
            return false;
        }
        String raw = rawPassword.toString();
        if (encoded.startsWith("$wp$")) {
            return matchesWpBcrypt(raw, encoded);
        }
        if (encoded.startsWith("$P$") || encoded.startsWith("$H$")) {
            return matchesPhpass(raw, encoded);
        }
        if (encoded.startsWith("$2a$") || encoded.startsWith("$2b$") || encoded.startsWith("$2y$")) {
            return bcrypt.matches(rawPassword, encoded);
        }
        if (encoded.length() <= 32) {
            return MessageDigest.isEqual(md5Hex(raw).getBytes(StandardCharsets.UTF_8),
                                         encoded.getBytes(StandardCharsets.UTF_8));
        }
        return false;
    }

    @Override
    public boolean upgradeEncoding(String encodedPassword) {
        if (encodedPassword == null || encodedPassword.isBlank()) {
            return true;
        }
        return encodedPassword.startsWith("$wp$")
                || encodedPassword.startsWith("$P$")
                || encodedPassword.startsWith("$H$")
                || encodedPassword.length() <= 32;
    }

    // ---- WordPress 6.8+ : "$wp" + bcrypt(base64(hmac_sha384(trim(pwd), "wp-sha384"))) ----
    private boolean matchesWpBcrypt(String raw, String encoded) {
        String bcryptPart = encoded.substring(3); // 去掉 "$wp"，剩 "$2y$..."
        try {
            Mac mac = Mac.getInstance("HmacSHA384");
            mac.init(new SecretKeySpec(WP_HMAC_KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA384"));
            byte[] digest = mac.doFinal(raw.trim().getBytes(StandardCharsets.UTF_8));
            String preHash = Base64.getEncoder().encodeToString(digest);
            return BCrypt.checkpw(preHash, bcryptPart);
        } catch (Exception e) {
            log.warn("WordPress bcrypt password verification failed because the stored hash is invalid", e);
            return false;
        }
    }

    // ---- phpass portable hash ($P$ / $H$) ----
    private boolean matchesPhpass(String raw, String setting) {
        String computed = cryptPrivate(raw, setting);
        if (computed.length() != 34) {
            return false;
        }
        return MessageDigest.isEqual(computed.getBytes(StandardCharsets.UTF_8),
                                     setting.getBytes(StandardCharsets.UTF_8));
    }

    private String cryptPrivate(String password, String setting) {
        String fail = "*0";
        if (setting.length() < 12) {
            return fail;
        }
        String id = setting.substring(0, 3);
        if (!id.equals("$P$") && !id.equals("$H$")) {
            return fail;
        }
        int countLog2 = ITOA64.indexOf(setting.charAt(3));
        if (countLog2 < 7 || countLog2 > 30) {
            return fail;
        }
        int count = 1 << countLog2;
        String salt = setting.substring(4, 12);
        if (salt.length() != 8) {
            return fail;
        }
        try {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            byte[] pwBytes = password.getBytes(StandardCharsets.UTF_8);
            byte[] saltBytes = salt.getBytes(StandardCharsets.UTF_8);
            md5.update(saltBytes);
            md5.update(pwBytes);
            byte[] hash = md5.digest();
            for (int i = 0; i < count; i++) {
                md5.reset();
                md5.update(hash);
                md5.update(pwBytes);
                hash = md5.digest();
            }
            return setting.substring(0, 12) + encode64(hash, 16);
        } catch (Exception e) {
            log.warn("WordPress phpass password verification failed because the stored hash is invalid", e);
            return fail;
        }
    }

    private String encode64(byte[] input, int count) {
        StringBuilder output = new StringBuilder();
        int i = 0;
        do {
            int value = input[i++] & 0xff;
            output.append(ITOA64.charAt(value & 0x3f));
            if (i < count) {
                value |= (input[i] & 0xff) << 8;
            }
            output.append(ITOA64.charAt((value >> 6) & 0x3f));
            if (i++ >= count) {
                break;
            }
            if (i < count) {
                value |= (input[i] & 0xff) << 16;
            }
            output.append(ITOA64.charAt((value >> 12) & 0x3f));
            if (i++ >= count) {
                break;
            }
            output.append(ITOA64.charAt((value >> 18) & 0x3f));
        } while (i < count);
        return output.toString();
    }

    private String md5Hex(String s) {
        try {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            byte[] d = md5.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) {
                sb.append(Character.forDigit((b >> 4) & 0xf, 16));
                sb.append(Character.forDigit(b & 0xf, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            log.error("Legacy MD5 password verification could not initialize the digest", e);
            return "";
        }
    }
}
