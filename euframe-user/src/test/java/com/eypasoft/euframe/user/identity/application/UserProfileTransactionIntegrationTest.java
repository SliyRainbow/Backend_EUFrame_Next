package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.user.growth.application.query.GrowthAccountSnapshot;

import com.eypasoft.euframe.security.TokenBlacklistService;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.api.AccountStatus;
import com.eypasoft.euframe.user.decoration.application.Appearance;
import com.eypasoft.euframe.user.decoration.application.WardrobeService;
import com.eypasoft.euframe.user.theme.application.ThemeService;
import com.eypasoft.euframe.user.growth.application.UserGrowthService;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Optional;
import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import com.eypasoft.euframe.user.identity.application.port.out.ExternalAccountPersistencePort;
import com.eypasoft.euframe.user.identity.domain.IdentityAccount;
import com.eypasoft.euframe.user.identity.application.port.out.FollowQueryPort;
import com.eypasoft.euframe.user.identity.application.port.out.IdentityAccountPersistencePort;
import com.eypasoft.euframe.user.identity.application.port.in.UserProfileUseCase;

class UserProfileTransactionIntegrationTest {
    @Test
    void profileReadsUseARepeatableReadSnapshotEvenWhenAnotherConnectionCommits() throws Exception {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE public.profile_tx_probe (value integer)");
        jdbc.update("INSERT INTO public.profile_tx_probe VALUES (1)");
        var users = mock(IdentityAccountPersistencePort.class);
        var follows = mock(FollowQueryPort.class);
        var growth = mock(UserGrowthService.class);
        when(growth.getAccountSnapshot(7L)).thenReturn(GrowthAccountSnapshot.empty());
        when(users.findById(7L)).thenAnswer(call -> {
            assertThat(jdbc.queryForObject("SHOW transaction_read_only", String.class)).isEqualTo("on");
            assertThat(jdbc.queryForObject("SHOW transaction_isolation", String.class)).isEqualTo("repeatable read");
            IdentityAccount user = new IdentityAccount();
            user.setId(7L);
            user.setStatus(AccountStatus.ACTIVE.code());
            user.setNickname("snapshot-" + jdbc.queryForObject("SELECT value FROM public.profile_tx_probe", Integer.class));
            return Optional.of(user);
        });
        when(follows.profileSummary(7L, null)).thenAnswer(call -> {
            try (var connection = source.getConnection(); var statement = connection.createStatement()) {
                statement.executeUpdate("UPDATE public.profile_tx_probe SET value = 2");
            }
            long count = jdbc.queryForObject("SELECT value FROM public.profile_tx_probe", Long.class);
            return new FollowQueryPort.ProfileFollowSummary(count, 0L, false, false);
        });
        var privacy = mock(com.eypasoft.euframe.user.identity.application.port.in.ManageUserPrivacyUseCase.class);
        when(privacy.get(7L)).thenReturn(new com.eypasoft.euframe.user.identity.application.privacy.UserPrivacySettings(
                true, true, false, com.eypasoft.euframe.user.identity.application.privacy.UserPrivacySettings.ProfileVisibility.PUBLIC));
        UserService target = new UserService(users, follows, mock(UserWalletService.class), growth, noDecorations(),
                mock(ThemeService.class), mock(ExternalAccountPersistencePort.class), mock(PasswordEncoder.class), mock(TokenBlacklistService.class),
                604800000L, Optional.empty(), Optional.empty(), Optional.empty(), privacy);
        ProxyFactory factory = new ProxyFactory(target);
        factory.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(source), new AnnotationTransactionAttributeSource()));
        UserProfileUseCase service = (UserProfileUseCase) factory.getProxy();
        try {
            var profile = service.getUserProfile(7L, null);
            assertThat(profile.getNickname()).isEqualTo("snapshot-1");
            assertThat(profile.getFollowerCount()).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT value FROM public.profile_tx_probe", Integer.class)).isEqualTo(2);
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        } finally { jdbc.execute("DROP TABLE public.profile_tx_probe"); }
    }

    /** 资料接口顺带取装扮；这里不关心装扮，给一个什么都没穿的衣柜。 */
    private static WardrobeService noDecorations() {
        WardrobeService wardrobe = mock(WardrobeService.class);
        when(wardrobe.appearanceOf(anyLong())).thenReturn(Appearance.NONE);
        return wardrobe;
    }
}
