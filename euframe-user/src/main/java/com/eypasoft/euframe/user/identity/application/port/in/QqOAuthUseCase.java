package com.eypasoft.euframe.user.identity.application.port.in;

import com.eypasoft.euframe.user.identity.application.LoginResult;

public interface QqOAuthUseCase {
    String authorizationUrl(String returnTo);
    CallbackResult callback(String code, String state);
    LoginResult completeLogin(String ticket, String browserState);
    LoginResult bind(String ticket, String browserState, String account, String password);
    record CallbackResult(String returnTo, String ticket, String loginTicket) { }
}
