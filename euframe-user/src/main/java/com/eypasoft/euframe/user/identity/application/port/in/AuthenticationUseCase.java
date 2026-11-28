package com.eypasoft.euframe.user.identity.application.port.in;

import com.eypasoft.euframe.user.identity.application.query.AccountSummary;
import com.eypasoft.euframe.user.identity.application.command.RegisterAccountCommand;
import com.eypasoft.euframe.user.identity.application.command.PasswordLoginCommand;
import com.eypasoft.euframe.user.identity.application.LoginResult;

public interface AuthenticationUseCase {
    void sendRegistrationCode(String email);
    AccountSummary register(RegisterAccountCommand command);
    LoginResult login(PasswordLoginCommand command);
    LoginResult loginNative(PasswordLoginCommand command);
}
