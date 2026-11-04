package com.eypasoft.euframe.system.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 后台「邮件」设置（{@code mail_config}）。密码（多数企业邮箱叫授权码）单独加密存储，由调用方解密后传入。
 *
 * @param auth          SMTP 认证（旧站 PHPMailer 的 SMTPAuth）：发信前用账号密码登录服务器。
 *                      公网邮箱服务都要求开着；只有内网里按来源地址放行的中继才会关掉
 * @param subjectPrefix 每封信标题前加的文字，如「[EquestriaMemory]」，空串表示不加
 * @param footerText    每封信正文最后附加的内容，如「此信为系统邮件，请不要直接回复」，空串表示不加
 */
record MailSettings(
        boolean enabled,
        String host,
        int port,
        Security security,
        boolean auth,
        String username,
        String password,
        String fromAddress,
        String fromName,
        String subjectPrefix,
        String footerText
) {
    static final String CONFIG_KEY = "mail_config";
    static final String PASSWORD_FIELD = "smtpPassword";
    static final int DEFAULT_PORT = 465;
    static final int MAX_PREFIX_LENGTH = 64;
    static final int MAX_FROM_NAME_LENGTH = 64;
    static final int MAX_FOOTER_LENGTH = 1000;

    private static final Pattern ADDRESS = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    /** 端口 465 一般是 SSL，587 一般是 STARTTLS，25 多半不加密 */
    enum Security { SSL, STARTTLS, NONE }

    static MailSettings read(Map<String, Object> config, String password) {
        Map<String, Object> c = config == null ? Map.of() : config;
        return new MailSettings(
                bool(c.get("mailEnabled"), false),
                text(c.get("smtpHost")),
                port(c.get("smtpPort")),
                security(c.get("smtpSecurity")),
                bool(c.get("smtpAuth"), true),
                text(c.get("smtpUsername")),
                password == null ? "" : password,
                text(c.get("fromAddress")),
                text(c.get("fromName")),
                text(c.get("subjectPrefix")),
                text(c.get("footerText"))
        );
    }

    /** 开着并且必填项齐全：服务器、端口、发件地址；要认证时还有账号与密码 */
    boolean configured() {
        return missing().isEmpty();
    }

    /**
     * 不看密码的「配好了」：前台每次渲染都要知道找回密码能不能用，不为此去解密密码。
     * 密码漏填时真正发信会报未配置，后台的测试邮件也会指出来。
     */
    boolean configuredApartFromPassword() {
        return enabled && !host.isBlank() && port > 0 && port <= 65_535 && isAddress(fromAddress)
                && (!auth || !username.isBlank());
    }

    /** 还差什么才能发信，按后台表单上的顺序；给测试邮件的失败说明用 */
    List<String> missing() {
        List<String> missing = new ArrayList<>();
        if (!enabled) missing.add("开启邮件发送");
        if (host.isBlank()) missing.add("SMTP 服务器地址");
        if (port <= 0 || port > 65_535) missing.add("SMTP 端口");
        if (auth && username.isBlank()) missing.add("SMTP 用户名");
        if (auth && password.isBlank()) missing.add("SMTP 密码");
        if (!isAddress(fromAddress)) missing.add("发件人邮箱");
        return missing;
    }

    String subject(String subject) {
        String base = oneLine(subject);
        if (subjectPrefix.isBlank()) return base;
        return subjectPrefix.endsWith(" ") ? subjectPrefix + base : subjectPrefix + " " + base;
    }

    String body(String body) {
        String base = body == null ? "" : body.stripTrailing();
        return footerText.isBlank() ? base : base + "\n\n--\n" + footerText.strip();
    }

    static boolean isAddress(String value) {
        return value != null && value.length() <= 254 && ADDRESS.matcher(value).matches();
    }

    /** 标题与发件人名称都进邮件头：换行会被当成新的头部，一律压成空格 */
    static String oneLine(String value) {
        return value == null ? "" : value.replaceAll("[\\r\\n]+", " ").strip();
    }

    static Security security(Object value) {
        if (value == null || String.valueOf(value).isBlank()) return Security.SSL;
        try {
            return Security.valueOf(String.valueOf(value).trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            return Security.SSL;
        }
    }

    private static int port(Object value) {
        if (value instanceof Number number) return number.intValue();
        if (value == null || String.valueOf(value).isBlank()) return DEFAULT_PORT;
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException invalid) {
            return -1;
        }
    }

    private static boolean bool(Object value, boolean fallback) {
        if (value == null) return fallback;
        return value instanceof Boolean b ? b : Boolean.parseBoolean(String.valueOf(value));
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
