package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.MailDeliveryException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.service.SystemMailSender;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.user.identity.application.port.out.EmailVerificationStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 发到邮箱的六位验证码：十分钟内有效、错五次作废、用一次就失效；同一邮箱一分钟只能要一次、一天最多十次。
 *
 * <p>码只以摘要入库，摘要用服务端密钥（由 JWT 密钥派生）做 HMAC，并混入用途、邮箱与账号，
 * 库被读走也推不出码，注册用的码也不能拿去重设别人的密码。</p>
 *
 * <p>发信是同步的，调用方不要在数据库事务里调 {@link #send}：等 SMTP 服务器时不占数据库连接。</p>
 */
@Slf4j
@Service
public class EmailVerificationService {

    static final Duration LIFETIME = Duration.ofMinutes(10);
    static final int MAX_ATTEMPTS = 5;
    private static final int RESEND_INTERVAL_SECONDS = 60;
    private static final int DAILY_LIMIT = 10;
    private static final Pattern CODE = Pattern.compile("^\\d{6}$");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final EmailVerificationStore store;
    private final SystemMailSender mail;
    private final RuntimeSettingsProvider settings;
    private final RateLimiter rateLimiter;
    private final byte[] key;

    public EmailVerificationService(
            EmailVerificationStore store,
            SystemMailSender mail,
            RuntimeSettingsProvider settings,
            RateLimiter rateLimiter,
            @Value("${jwt.secret}") String serverSecret
    ) {
        this.store = store;
        this.mail = mail;
        this.settings = settings;
        this.rateLimiter = rateLimiter;
        this.key = deriveKey(serverSecret);
    }

    /** 邮件服务能不能用：不能用时发码的入口直接说明，不让人填完才失败 */
    public boolean mailAvailable() {
        return mail.available();
    }

    /**
     * 生成一张新码并发出去。能不能发（邮箱是否已注册、账号是否正常）由调用方先判断。
     *
     * @param account 写进邮件的账号名，让收信人知道是哪个账号；注册时为 null
     */
    public void send(EmailVerificationPurpose purpose, String email, Long userId, String account) {
        reserve(purpose, email);
        deliver(purpose, email, userId, account);
    }

    /**
     * 占一次发码的名额：邮件服务可用、这个邮箱没发得太勤。找回密码在查账号之前就占，
     * 不论邮箱有没有注册，限流的表现都一样。
     */
    public void reserve(EmailVerificationPurpose purpose, String email) {
        String normalized = normalize(email);
        if (!mail.available()) throw new BusinessException(503, "邮件服务暂不可用，请联系管理员");
        String throttle = "auth:email-code:" + purpose.name().toLowerCase(Locale.ROOT) + ":" + normalized;
        if (!rateLimiter.tryAcquire(throttle + ":minute", 1, RESEND_INTERVAL_SECONDS)) {
            throw new BusinessException(429, "验证码发送太频繁，请一分钟后再试");
        }
        if (!rateLimiter.tryAcquire(throttle + ":day", DAILY_LIMIT, Duration.ofDays(1).toSeconds())) {
            throw new BusinessException(429, "今天给这个邮箱发的验证码太多了，请明天再试");
        }
    }

    /** 已经 {@link #reserve 占过名额}：生成、存摘要、发信 */
    public void deliver(EmailVerificationPurpose purpose, String email, Long userId, String account) {
        String normalized = normalize(email);
        String code = "%06d".formatted(RANDOM.nextInt(1_000_000));
        store.save(purpose, normalized, userId, digest(purpose, normalized, userId, code), LIFETIME);
        try {
            mail.send(new SystemMailSender.SystemMail(normalized, subject(purpose), body(purpose, code, account)));
        } catch (MailDeliveryException failure) {
            log.warn("Verification mail was not delivered purpose={} failure={}", purpose, failure.failure());
            throw new BusinessException(503, "验证码邮件没能发出，请稍后再试");
        }
    }

    /**
     * 核对并用掉验证码。在调用方的事务里执行：后面的写入失败回滚时，这张码也恢复可用；
     * 填错的次数另起事务记下，不随调用方回滚丢掉。
     */
    @Transactional
    public void consume(EmailVerificationPurpose purpose, String email, Long userId, String code) {
        String normalized = normalize(email);
        String candidate = code == null ? "" : code.trim();
        if (!CODE.matcher(candidate).matches()) throw new BusinessException("请输入邮件里的 6 位验证码");
        if (store.consume(purpose, normalized, userId, digest(purpose, normalized, userId, candidate), MAX_ATTEMPTS)) return;
        int attempts = store.recordFailure(purpose, normalized, userId, MAX_ATTEMPTS);
        if (attempts < 0) throw new BusinessException("验证码已失效，请重新获取");
        if (attempts >= MAX_ATTEMPTS) throw new BusinessException("验证码错误次数太多，请重新获取");
        throw new BusinessException("验证码不正确，还可以再试 " + (MAX_ATTEMPTS - attempts) + " 次");
    }

    static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    String digest(EmailVerificationPurpose purpose, String email, Long userId, String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            String message = purpose.name() + "\n" + email + "\n" + (userId == null ? "" : userId) + "\n" + code;
            return HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("HmacSHA256 is unavailable", impossible);
        }
    }

    private static byte[] deriveKey(String serverSecret) {
        if (serverSecret == null || serverSecret.isBlank()) throw new IllegalStateException("jwt.secret is required");
        try {
            // 与签 JWT 的密钥分开：同一个秘密派生出专用于验证码的一把
            return MessageDigest.getInstance("SHA-256")
                    .digest(("euframe:email-verification\n" + serverSecret).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private static String subject(EmailVerificationPurpose purpose) {
        return switch (purpose) {
            case REGISTER -> "注册验证码";
            case RESET_PASSWORD -> "找回密码验证码";
            case CHANGE_EMAIL -> "更换邮箱验证码";
        };
    }

    private String body(EmailVerificationPurpose purpose, String code, String account) {
        String site = settings.siteName();
        String action = switch (purpose) {
            case REGISTER -> "你正在注册" + site + "。";
            case RESET_PASSWORD -> "你正在找回" + site + "账号「" + account + "」的密码。";
            case CHANGE_EMAIL -> "你正在把" + site + "账号「" + account + "」的邮箱换成这个地址。";
        };
        String ignore = purpose == EmailVerificationPurpose.RESET_PASSWORD
                ? "如果不是你本人操作，忽略这封邮件即可，密码不会改变。"
                : "如果不是你本人操作，忽略这封邮件即可。";
        return action + "\n\n验证码：" + code + "\n\n" + LIFETIME.toMinutes() + " 分钟内有效，请不要告诉任何人。" + ignore;
    }
}
