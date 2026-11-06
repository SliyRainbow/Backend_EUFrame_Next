package com.eypasoft.euframe.user.identity.application.port.out;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.QqOAuthSettings;

/** Exchanges an authorization code for a QQ identity verified against this application's client ID. */
public interface QqIdentityProvider {
    String exchangeCode(QqOAuthSettings settings, String code);
}
