package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.service.MailDeliveryException;
import com.eypasoft.euframe.common.service.MailDeliveryException.Failure;
import com.eypasoft.euframe.common.service.SystemMailSender;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import javax.net.ssl.SSLException;
import java.io.UnsupportedEncodingException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Properties;

/**
 * 按后台「邮件」设置发信。每封信都现读设置（配置有缓存，密码从加密存储里解出），
 * 所以后台改完保存，下一封就按新设置发，不用重启。
 */
@Slf4j
@Service
public class SmtpMailSender implements SystemMailSender {

    static final int CONNECT_TIMEOUT_MS = 10_000;
    static final int IO_TIMEOUT_MS = 15_000;

    private final SysConfigService configs;
    private final SystemConfigurationSecrets secrets;

    public SmtpMailSender(SysConfigService configs, SystemConfigurationSecrets secrets) {
        this.configs = configs;
        this.secrets = secrets;
    }

    @Override
    public boolean available() {
        try {
            return settings().configured();
        } catch (RuntimeException unreadable) {
            log.warn("Mail settings could not be read: {}", unreadable.getClass().getSimpleName());
            return false;
        }
    }

    @Override
    public void send(SystemMail mail) {
        MailSettings settings = settings();
        if (!settings.configured()) {
            throw new MailDeliveryException(Failure.NOT_CONFIGURED, "还需要：" + String.join("、", settings.missing()), null);
        }
        JavaMailSenderImpl sender = sender(settings);
        try {
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
            String fromName = MailSettings.oneLine(settings.fromName());
            if (fromName.isEmpty()) helper.setFrom(settings.fromAddress());
            else helper.setFrom(settings.fromAddress(), fromName);
            helper.setTo(mail.to());
            helper.setSubject(settings.subject(mail.subject()));
            helper.setText(settings.body(mail.body()), false);
            sender.send(message);
        } catch (MessagingException | UnsupportedEncodingException | MailException failure) {
            MailDeliveryException classified = classify(failure);
            log.warn("System mail was not delivered failure={} detail={}", classified.failure(), classified.getMessage());
            throw classified;
        }
    }

    MailSettings settings() {
        return MailSettings.read(configs.getConfig(MailSettings.CONFIG_KEY),
                secrets.read(MailSettings.CONFIG_KEY, MailSettings.PASSWORD_FIELD));
    }

    /** 每次按当前设置新建：不复用连接，JavaMailSenderImpl 本身也不持有连接 */
    static JavaMailSenderImpl sender(MailSettings settings) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(settings.host());
        sender.setPort(settings.port());
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());
        if (settings.auth()) {
            sender.setUsername(settings.username());
            sender.setPassword(settings.password());
        }
        Properties properties = sender.getJavaMailProperties();
        properties.setProperty("mail.transport.protocol", "smtp");
        properties.setProperty("mail.smtp.auth", Boolean.toString(settings.auth()));
        properties.setProperty("mail.smtp.connectiontimeout", Integer.toString(CONNECT_TIMEOUT_MS));
        properties.setProperty("mail.smtp.timeout", Integer.toString(IO_TIMEOUT_MS));
        properties.setProperty("mail.smtp.writetimeout", Integer.toString(IO_TIMEOUT_MS));
        switch (settings.security()) {
            case SSL -> {
                properties.setProperty("mail.smtp.ssl.enable", "true");
                properties.setProperty("mail.smtp.ssl.checkserveridentity", "true");
            }
            case STARTTLS -> {
                // required：服务器不支持 STARTTLS 时宁可失败，也不退回明文把密码发出去
                properties.setProperty("mail.smtp.starttls.enable", "true");
                properties.setProperty("mail.smtp.starttls.required", "true");
                properties.setProperty("mail.smtp.ssl.checkserveridentity", "true");
            }
            case NONE -> { }
        }
        return sender;
    }

    /**
     * 顺着异常链找出卡在哪一步。Spring 的 {@link MailSendException} 把每封信的失败放在
     * {@code getMessageExceptions()} 里而不是 cause 上，要一并展开。
     */
    static MailDeliveryException classify(Throwable failure) {
        Deque<Throwable> pending = new ArrayDeque<>();
        Map<Throwable, Boolean> seen = new IdentityHashMap<>();
        pending.add(failure);
        Failure kind = Failure.OTHER;
        Throwable deepest = failure;
        while (!pending.isEmpty()) {
            Throwable current = pending.poll();
            if (current == null || seen.put(current, Boolean.TRUE) != null) continue;
            deepest = current;
            Failure found = kindOf(current);
            if (found != Failure.OTHER) {
                kind = found;
                break;
            }
            if (current instanceof MailSendException send) pending.addAll(java.util.List.of(send.getMessageExceptions()));
            if (current.getCause() != null) pending.add(current.getCause());
        }
        return new MailDeliveryException(kind, detail(deepest), failure);
    }

    private static Failure kindOf(Throwable failure) {
        if (failure instanceof MailAuthenticationException || failure instanceof AuthenticationFailedException) return Failure.AUTHENTICATION;
        if (failure instanceof SSLException) return Failure.TLS;
        if (failure instanceof UnknownHostException || failure instanceof ConnectException
                || failure instanceof NoRouteToHostException || failure instanceof SocketTimeoutException) return Failure.CONNECTION;
        if (failure instanceof AddressException) return Failure.RECIPIENT_REJECTED;
        if (failure instanceof SendFailedException rejected
                && rejected.getInvalidAddresses() != null && rejected.getInvalidAddresses().length > 0) return Failure.RECIPIENT_REJECTED;
        return Failure.OTHER;
    }

    /** 服务器的原话（如「535 Error: authentication failed」）对排查最有用；只取一行，不带堆栈 */
    private static String detail(Throwable failure) {
        String message = failure.getMessage();
        if (message == null || message.isBlank()) return failure.getClass().getSimpleName();
        String line = message.strip().lines().findFirst().orElse("");
        return line.length() <= 300 ? line : line.substring(0, 300);
    }
}
