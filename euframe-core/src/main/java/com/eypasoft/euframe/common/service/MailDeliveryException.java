package com.eypasoft.euframe.common.service;

/**
 * 邮件没发出去。{@link Failure} 说明卡在哪一步：后台的「发送测试邮件」据此给出排查方向，
 * 面向用户的接口只说「发送失败，请稍后再试」，不把服务器细节透给访客。
 */
public class MailDeliveryException extends RuntimeException {

    public enum Failure {
        /** 后台没开启邮件发送，或必填项没填齐 */
        NOT_CONFIGURED,
        /** 连不上服务器：地址、端口不对，或被防火墙挡住 */
        CONNECTION,
        /** 加密握手失败：多半是加密方式与端口不匹配 */
        TLS,
        /** SMTP 认证失败：用户名或密码（授权码）不对 */
        AUTHENTICATION,
        /** 服务器拒收了收件地址 */
        RECIPIENT_REJECTED,
        OTHER
    }

    private final Failure failure;

    public MailDeliveryException(Failure failure, String message, Throwable cause) {
        super(message, cause);
        this.failure = failure;
    }

    public Failure failure() {
        return failure;
    }
}
