package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest;
import com.eypasoft.euframe.user.growth.application.UserGrowthService;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class AuthServiceRuntimePolicyTest {
    @Test void registrationGateRunsBeforePersistence() {
        RuntimeSettingsProvider settings=mock(RuntimeSettingsProvider.class);
        AuthService service = new AuthService(mock(com.eypasoft.euframe.user.identity.adapter.out.persistence.UserRepository.class),
                mock(org.springframework.security.crypto.password.PasswordEncoder.class),
                mock(com.eypasoft.euframe.common.utils.JwtUtil.class), settings,
                mock(UserGrowthService.class), mock(UserWalletService.class),
                mock(RefreshSessionService.class));
        when(settings.allowRegistration()).thenReturn(false);
        assertThrows(BusinessException.class,()->service.register(new RegisterRequest()));
    }
}
