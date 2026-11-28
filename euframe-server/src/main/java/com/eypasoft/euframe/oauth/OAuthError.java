package com.eypasoft.euframe.oauth;

import org.springframework.http.HttpStatus;

/** OAuth protocol errors have their own wire format, independent of the REST resource envelope. */
final class OAuthError extends RuntimeException {
    private final HttpStatus status;
    OAuthError(HttpStatus status, String error) {
        super(error);
        this.status = status;
    }
    HttpStatus status() { return status; }
    static OAuthError invalidRequest() { return new OAuthError(HttpStatus.BAD_REQUEST, "invalid_request"); }
    static OAuthError invalidClient() { return new OAuthError(HttpStatus.UNAUTHORIZED, "invalid_client"); }
}
