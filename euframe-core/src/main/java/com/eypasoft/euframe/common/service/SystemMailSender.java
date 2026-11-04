package com.eypasoft.euframe.common.service;

/**
 * 站点发出的邮件（注册验证码、找回密码、更换邮箱），由 system 模块按后台「邮件」设置实现。
 *
 * <p>SMTP 服务器、账号与密码只在后台配置、密码加密存库，不读环境变量；改了设置，下一封信就按新设置发。
 * 接口放在 euframe-core，与 {@link RuntimeSettingsProvider} 同一模式：身份模块发验证码不必在编译期依赖 system。</p>
 */
public interface SystemMailSender {

    /** 后台开启了邮件发送，并且服务器、发件人（需要 SMTP 认证时还有账号密码）都填齐了 */
    boolean available();

    /**
     * 同步发一封纯文本邮件，按后台设置加上标题前缀与底部附加内容。连接与读写都有超时，
     * 调用方不要在数据库事务里调用它，免得等 SMTP 服务器时占着连接。
     *
     * @throws MailDeliveryException 未配置、连不上服务器、加密握手失败、认证失败、收件地址被拒
     */
    void send(SystemMail mail);

    record SystemMail(String to, String subject, String body) {
        public SystemMail {
            if (to == null || to.isBlank()) throw new IllegalArgumentException("recipient is required");
            subject = subject == null ? "" : subject;
            body = body == null ? "" : body;
        }
    }
}
