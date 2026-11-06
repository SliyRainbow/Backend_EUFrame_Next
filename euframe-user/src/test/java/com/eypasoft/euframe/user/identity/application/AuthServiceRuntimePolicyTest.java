package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.user.growth.application.UserGrowthService;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.User;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.UserRepository;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 注册的后台开关：关闭注册时什么也不写；要求验证邮箱时凭验证码注册，邮件发不出去就不开放注册。 */
class AuthServiceRuntimePolicyTest {
    private final UserRepository users = mock(UserRepository.class);
    private final RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
    private final EmailVerificationService verification = mock(EmailVerificationService.class);
    private final AuthService service = new AuthService(users, mock(PasswordEncoder.class), mock(JwtUtil.class), settings,
            mock(UserGrowthService.class), mock(UserWalletService.class), mock(RefreshSessionService.class), verification);

    @Test void registrationPreservesChineseDisplayNameAndAcceptsTheHttpUsernameContract() {
        when(settings.allowRegistration()).thenReturn(true);
        when(users.saveAndFlush(any())).thenAnswer(invocation -> {
            User user = invocation.getArgument(0);
            user.setId(11L);
            return user;
        });
        var request = request(null);
        request.setUsername("pony-fan");
        request.setNickname("  小马爱好者  ");
        var result = service.register(request);
        assertEquals("pony-fan", result.username());
        assertEquals("小马爱好者", result.nickname());
    }

    @Test void usernameLimitsAgreeBetweenHttpValidationAndApplicationCalls() {
        when(settings.allowRegistration()).thenReturn(true);
        when(users.saveAndFlush(any())).thenAnswer(invocation -> {
            User user = invocation.getArgument(0);
            user.setId(11L);
            return user;
        });
        try (var factory = jakarta.validation.Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            for (String username : java.util.List.of("a-b", "a".repeat(30))) {
                var request = request(null);
                request.setUsername(username);
                assertEquals(0, validator.validate(request).size());
                assertEquals(username, service.register(request).username());
            }
            for (String username : java.util.List.of("ab", "a".repeat(31), "中文用户名")) {
                var request = request(null);
                request.setUsername(username);
                org.junit.jupiter.api.Assertions.assertFalse(validator.validate(request).isEmpty());
                assertThrows(BusinessException.class, () -> service.register(request));
            }
        }
    }

    @Test void registrationGateRunsBeforePersistence() {
        when(settings.allowRegistration()).thenReturn(false);
        assertThrows(BusinessException.class, () -> service.register(new RegisterRequest()));
        verify(users, never()).saveAndFlush(any());
    }

    @Test void requiredEmailVerificationUsesTheCodeOnlyAfterTheFixableChecks() {
        when(settings.allowRegistration()).thenReturn(true);
        when(settings.requireEmailVerification()).thenReturn(true);
        when(verification.mailAvailable()).thenReturn(true);
        User saved = new User();
        saved.setId(11L);
        saved.setUsername("pony_fan");
        when(users.saveAndFlush(any())).thenReturn(saved);

        // 用户名被占：改了再交，验证码不能白白用掉
        when(users.existsByUsername("pony_fan")).thenReturn(true);
        assertThrows(BusinessException.class, () -> service.register(request("123456")));
        verify(verification, never()).consume(any(), any(), any(), any());

        when(users.existsByUsername("pony_fan")).thenReturn(false);
        service.register(request("123456"));
        verify(verification).consume(EmailVerificationPurpose.REGISTER, "pony@example.test", null, "123456");
    }

    @Test void requiredEmailVerificationClosesRegistrationWhenMailIsDown() {
        when(settings.allowRegistration()).thenReturn(true);
        when(settings.requireEmailVerification()).thenReturn(true);
        when(verification.mailAvailable()).thenReturn(false);

        assertEquals(503, assertThrows(BusinessException.class, () -> service.register(request("123456"))).getCode());
        verify(users, never()).saveAndFlush(any());
    }

    @Test void registrationCodesAreOnlySentWhenVerificationIsRequired() {
        when(settings.allowRegistration()).thenReturn(true);
        assertThrows(BusinessException.class, () -> service.sendRegistrationCode("pony@example.test"));

        when(settings.requireEmailVerification()).thenReturn(true);
        when(users.existsByEmail("taken@example.test")).thenReturn(true);
        assertEquals("该邮箱已被注册", assertThrows(BusinessException.class,
                () -> service.sendRegistrationCode("taken@example.test")).getMessage());
        verify(verification, never()).send(any(), any(), any(), any());

        service.sendRegistrationCode("pony@example.test");
        verify(verification).send(EmailVerificationPurpose.REGISTER, "pony@example.test", null, null);
    }

    private static RegisterRequest request(String code) {
        RegisterRequest request = new RegisterRequest();
        request.setUsername("pony_fan");
        request.setEmail("pony@example.test");
        request.setPassword("Password123");
        request.setCode(code);
        return request;
    }
}
