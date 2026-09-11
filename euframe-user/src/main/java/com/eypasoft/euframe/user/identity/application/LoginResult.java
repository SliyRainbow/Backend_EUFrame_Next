package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.user.identity.adapter.in.web.dto.LoginResponse;

/**
 * Internal authentication result. The long-lived JWT is consumed only by the
 * controller to create an HttpOnly cookie and is never serialized as the
 * browser login response body.
 */
public record LoginResult(String token, LoginResponse response) {
}
