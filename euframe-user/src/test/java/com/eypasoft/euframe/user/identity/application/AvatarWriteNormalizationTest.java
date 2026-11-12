package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.user.decoration.application.Appearance;
import com.eypasoft.euframe.user.decoration.application.WardrobeService;
import com.eypasoft.euframe.user.theme.application.ThemeService;
import com.eypasoft.euframe.user.growth.application.UserGrowthService;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.UserUpdateDTO;
import com.eypasoft.euframe.user.identity.application.port.out.ExternalAccountPersistencePort;
import com.eypasoft.euframe.user.identity.domain.IdentityAccount;
import com.eypasoft.euframe.user.identity.application.port.out.FollowQueryPort;
import com.eypasoft.euframe.user.identity.application.port.out.IdentityAccountPersistencePort;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AvatarWriteNormalizationTest {
    @Test
    void registrationNormalizesConfiguredDefaultAvatarBeforeSave() {
        IdentityAccountPersistencePort users = mock(IdentityAccountPersistencePort.class);
        PasswordEncoder passwords = mock(PasswordEncoder.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        UserGrowthService growth = mock(UserGrowthService.class);
        UserWalletService wallet = mock(UserWalletService.class);
        AuthService service = new AuthService(users, passwords, mock(JwtUtil.class), settings, growth, wallet,
                mock(RefreshSessionService.class), mock(EmailVerificationService.class));

        when(settings.allowRegistration()).thenReturn(true);
        when(settings.defaultAvatarUrl()).thenReturn("http://q.qlogo.cn/g?b=qq&nk=1&s=100");
        when(passwords.encode("Password1")).thenReturn("encoded");
        when(users.save(any(IdentityAccount.class))).thenAnswer(invocation -> {
            IdentityAccount user = invocation.getArgument(0);
            user.setId(1L);
            return user;
        });

        RegisterRequest request = new RegisterRequest();
        request.setUsername("tester");
        request.setEmail("tester@example.com");
        request.setPassword("Password1");
        service.register(request.toCommand());

        verify(users).save(org.mockito.ArgumentMatchers.argThat(user ->
                "https://q.qlogo.cn/g?b=qq&nk=1&s=100".equals(user.getAvatar())));
        verify(wallet).initializeAccount(1L);
        verify(growth).initializeAccount(1L);
    }

    @Test
    void profileUpdateRejectsGenericExternalHttpBeforeSave() {
        IdentityAccountPersistencePort users = mock(IdentityAccountPersistencePort.class);
        UserService service = new UserService(
                users,
                mock(FollowQueryPort.class),
                mock(UserWalletService.class),
                mock(UserGrowthService.class),
                noDecorations(),
                mock(ThemeService.class),
                mock(ExternalAccountPersistencePort.class),
                mock(PasswordEncoder.class),
                mock(TokenBlacklistService.class),
                604_800_000L,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                mock(com.eypasoft.euframe.user.identity.application.port.in.ManageUserPrivacyUseCase.class)
        );
        IdentityAccount user = new IdentityAccount();
        user.setId(7L);
        when(users.lockById(7L)).thenReturn(Optional.of(user));
        UserUpdateDTO request = new UserUpdateDTO();
        request.setAvatar("http://images.example.com/avatar.png");

        BusinessException error = assertThrows(BusinessException.class, () -> service.updateProfile(7L, request.toCommand()));
        assertEquals("头像 URL 不安全或格式不正确", error.getMessage());
    }

    /** 资料接口顺带取装扮；这里不关心装扮，给一个什么都没穿的衣柜。 */
    private static WardrobeService noDecorations() {
        WardrobeService wardrobe = mock(WardrobeService.class);
        when(wardrobe.appearanceOf(anyLong())).thenReturn(Appearance.NONE);
        return wardrobe;
    }
}
