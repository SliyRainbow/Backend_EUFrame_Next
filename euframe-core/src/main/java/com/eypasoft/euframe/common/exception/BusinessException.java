package com.eypasoft.euframe.common.exception;

import lombok.Getter;

@Getter
public class BusinessException extends RuntimeException {
    private final Integer code;
    private final String messageKey;
    private final Object[] messageArguments;

    public BusinessException(String message) {
        this(400, message);
    }

    public BusinessException(Integer code, String message) {
        super(message);
        this.code = code;
        this.messageKey = null;
        this.messageArguments = new Object[0];
    }

    public BusinessException(Integer code, String messageKey, String defaultMessage, Object... arguments) {
        super(defaultMessage);
        if (messageKey == null || !messageKey.matches("[a-z][a-z0-9_.]+")) throw new IllegalArgumentException("Invalid business message key");
        this.code = code;
        this.messageKey = messageKey;
        this.messageArguments = arguments == null ? new Object[0] : arguments.clone();
    }

    public Object[] getMessageArguments() { return messageArguments.clone(); }
}
