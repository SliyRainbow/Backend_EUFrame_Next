package com.eypasoft.euframe.common.exception;

import lombok.Getter;

@Getter
public class BusinessException extends RuntimeException {
    private final FailureReason reason;
    private final String messageKey;
    private final Object[] messageArguments;

    public BusinessException(String message) {
        this(400, message);
    }

    public BusinessException(int status, String message) {
        this(FailureReason.forStatus(status), message);
    }

    public BusinessException(FailureReason reason, String message) {
        this(reason, null, message);
    }

    public BusinessException(int status, String messageKey, String defaultMessage, Object... arguments) {
        this(new FailureReason(status, messageKey), messageKey, defaultMessage, arguments);
    }

    public BusinessException(FailureReason reason, String messageKey, String defaultMessage, Object... arguments) {
        super(defaultMessage);
        this.reason = java.util.Objects.requireNonNull(reason);
        this.messageKey = messageKey;
        this.messageArguments = arguments == null ? new Object[0] : arguments.clone();
    }

    public int getStatus() { return reason.status(); }
    public Object[] getMessageArguments() { return messageArguments.clone(); }
}
