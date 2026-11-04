package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.user.api.AccountStatus;
import com.eypasoft.euframe.user.decoration.application.Appearance;
import com.eypasoft.euframe.user.decoration.application.WardrobeService;
import com.eypasoft.euframe.user.theme.application.ActiveTheme;
import com.eypasoft.euframe.user.theme.application.ThemeService;
import com.eypasoft.euframe.user.theme.domain.ThemeSettings;
import com.eypasoft.euframe.user.growth.application.UserGrowthService;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.UserProfileResponse;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.ExternalAccountRepository;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.User;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.UserFollow;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.UserFollowRepository;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.UserRepository;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * B22 显式投影的回归锁：公开资料与关注列表不得泄露登录名、联系方式、钱包、
 * 生日、privacy 与 IP 归属地；资料卡字段按隐私档位下发。
 */
class UserPublicProfileProjectionTest {

    private final UserRepository users = mock(UserRepository.class);
    private final UserFollowRepository follows = mock(UserFollowRepository.class);
    private final UserGrowthService growth = mock(UserGrowthService.class);
    private final ExternalAccountRepository externalAccounts = mock(ExternalAccountRepository.class);
    private final ThemeService themes = mock(ThemeService.class);
    private final UserService service = new UserService(users, follows, mock(UserWalletService.class), growth, noDecorations(),
            themes, externalAccounts, mock(PasswordEncoder.class), mock(TokenBlacklistService.class),
            604800000L, Optional.empty(), Optional.empty(), Optional.empty());

    private static User sensitiveUser(Long id, String privacy) {
        User user = new User();
        user.setId(id);
        user.setUsername("login-" + id);
        user.setEmail("user" + id + "@example.com");
        user.setPhone("1380000" + id);
        user.setQqId("10000" + id);
        user.setNickname("昵称" + id);
        user.setAvatar("https://cdn.example.com/avatar.png");
        user.setBanner("https://cdn.example.com/banner.png");
        user.setBio("简介");
        user.setRole("USER");
        user.setStatus(AccountStatus.ACTIVE.code());
        user.setPrivacy(privacy);
        user.setBirthday(LocalDate.of(2000, 1, 1));
        user.setGender("FEMALE");
        user.setRace("PEGASUS");
        user.setLocation("云中城");
        user.setIpLocation("精确到运营商的归属地");
        return user;
    }

    @Test
    void publicProfileNeverLeaksCredentialsContactOrWalletFields() {
        when(users.findById(7L)).thenReturn(Optional.of(sensitiveUser(7L, "PUBLIC")));
        when(growth.getAccountSnapshot(7L)).thenReturn(UserGrowthService.GrowthAccountSnapshot.empty());

        UserProfileResponse profile = service.getUserProfile(7L, 99L);

        assertThat(profile.getNickname()).isEqualTo("昵称7");
        assertThat(profile.getStanding()).isEqualTo("ACTIVE");
        assertThat(profile.getUsername()).isNull();
        assertThat(profile.getEmail()).isNull();
        assertThat(profile.getPhone()).isNull();
        assertThat(profile.getQqId()).isNull();
        assertThat(profile.getBalance()).isNull();
        assertThat(profile.getPoints()).isNull();
        assertThat(profile.getBirthday()).isNull();
        assertThat(profile.getPrivacy()).isNull();
        assertThat(profile.getIpLocation()).isNull();
        assertThat(profile.isQqBound()).isFalse();
        assertThat(profile.isWxBound()).isFalse();
        // PUBLIC 档位：资料卡字段可见
        assertThat(profile.getGender()).isEqualTo("FEMALE");
        assertThat(profile.getRace()).isEqualTo("PEGASUS");
        assertThat(profile.getLocation()).isEqualTo("云中城");
    }

    @Test
    void privateProfileHidesProfileCardFieldsFromStrangers() {
        when(users.findById(7L)).thenReturn(Optional.of(sensitiveUser(7L, "PRIVATE")));
        when(growth.getAccountSnapshot(7L)).thenReturn(UserGrowthService.GrowthAccountSnapshot.empty());

        UserProfileResponse profile = service.getUserProfile(7L, 99L);

        assertThat(profile.getGender()).isNull();
        assertThat(profile.getRace()).isNull();
        assertThat(profile.getLocation()).isNull();
    }

    /**
     * 封禁账号与系统占位账号没有公开主页：名字和头像还在（评论、楼层上要认得出是谁），
     * 简介、横幅、资料卡都不给，计数与关注状态也不去查。
     */
    @Test
    void bannedAndSystemAccountsKeepOnlyTheirNameAndAvatar() {
        for (AccountStatus status : List.of(AccountStatus.BANNED, AccountStatus.SYSTEM)) {
            User user = sensitiveUser(7L, "PUBLIC");
            user.setStatus(status.code());
            when(users.findById(7L)).thenReturn(Optional.of(user));
            when(growth.getAccountSnapshot(7L)).thenReturn(UserGrowthService.GrowthAccountSnapshot.empty());

            UserProfileResponse profile = service.getUserProfile(7L, 99L);

            assertThat(profile.getStanding()).isEqualTo(status.name());
            assertThat(profile.getNickname()).isEqualTo("昵称7");
            assertThat(profile.getAvatar()).isEqualTo("https://cdn.example.com/avatar.png");
            assertThat(profile.getBio()).isNull();
            assertThat(profile.getBanner()).isNull();
            assertThat(profile.getGender()).isNull();
            assertThat(profile.getLocation()).isNull();
            assertThat(profile.getFollowerCount()).isZero();
            assertThat(profile.isFollowed()).isFalse();
        }
        verify(follows, never()).countByFollowingId(anyLong());
    }

    /** 主题是本人自己做的、只对本人生效：看自己时带上，别人看不到，也不替别人去查。 */
    @Test
    void theThemeComesOnlyWithOnesOwnProfile() {
        when(users.findById(7L)).thenReturn(Optional.of(sensitiveUser(7L, "PUBLIC")));
        when(growth.getAccountSnapshot(7L)).thenReturn(UserGrowthService.GrowthAccountSnapshot.empty());
        ActiveTheme mine = new ActiveTheme(ThemeSettings.SCHEMA_VERSION,
                new ThemeSettings(null, ThemeSettings.Corners.LARGE, null, null, null, null, null, null));
        when(themes.activeThemeOf(7L)).thenReturn(Optional.of(mine));

        assertThat(service.getUserProfile(7L, 7L).getTheme()).isEqualTo(mine);
        assertThat(service.getUserProfile(7L, 99L).getTheme()).isNull();
        assertThat(service.getUserProfile(7L, null).getTheme()).isNull();
        verify(themes).activeThemeOf(7L);
    }

    @Test
    void followerListUsesTheSamePublicProjection() {
        UserFollow relation = new UserFollow();
        relation.setFollowerId(7L);
        relation.setFollowingId(1L);
        when(follows.findByFollowingId(eq(1L), any())).thenReturn(new PageImpl<>(List.of(relation)));
        when(users.findAllById(List.of(7L))).thenReturn(List.of(sensitiveUser(7L, "PUBLIC")));
        when(growth.getAccountSnapshots(anyCollection()))
                .thenReturn(Map.of(7L, UserGrowthService.GrowthAccountSnapshot.empty()));

        UserProfileResponse item = service.getFollowers(1L, 1, 20).content().get(0);

        assertThat(item.getNickname()).isEqualTo("昵称7");
        assertThat(item.getUsername()).isNull();
        assertThat(item.getIpLocation()).isNull();
        assertThat(item.getEmail()).isNull();
        assertThat(item.getBalance()).isNull();
        assertThat(item.getGender()).isNull();
        assertThat(item.getLocation()).isNull();
    }

    /** 资料接口顺带取装扮；这里不关心装扮，给一个什么都没穿的衣柜。 */
    private static WardrobeService noDecorations() {
        WardrobeService wardrobe = mock(WardrobeService.class);
        when(wardrobe.appearanceOf(anyLong())).thenReturn(Appearance.NONE);
        return wardrobe;
    }
}
