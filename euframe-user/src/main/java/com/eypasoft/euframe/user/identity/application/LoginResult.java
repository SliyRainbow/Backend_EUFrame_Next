package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.user.identity.application.port.in.RefreshSessionUseCase;

import com.eypasoft.euframe.user.identity.application.query.AccountSummary;

/**
 * Internal authentication result. The long-lived JWT and the raw refresh token
 * are consumed only by the controller (HttpOnly cookies) and are never
 * serialized as the browser login response body.
 */
public record LoginResult(String token, AccountSummary response,
                          RefreshSessionUseCase.IssuedSession refresh) {
    @Override public String toString() { return "LoginResult"; }
}
