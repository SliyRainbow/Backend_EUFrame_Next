package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.user.identity.adapter.in.web.dto.LoginResponse;

/**
 * Internal authentication result. The long-lived JWT and the raw refresh token
 * are consumed only by the controller (HttpOnly cookies) and are never
 * serialized as the browser login response body.
 */
public record LoginResult(String token, LoginResponse response,
                          RefreshSessionService.IssuedSession refresh) {
}
