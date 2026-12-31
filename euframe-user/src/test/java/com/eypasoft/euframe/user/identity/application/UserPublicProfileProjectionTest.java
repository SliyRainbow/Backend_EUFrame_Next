package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.user.growth.application.query.GrowthAccountSnapshot;

import com.eypasoft.euframe.security.TokenBlacklistService;
import com.eypasoft.euframe.user.api.AccountStatus;
import com.eypasoft.euframe.user.decoration.application.Appearance;
import com.eypasoft.euframe.user.decoration.application.WardrobeService;
import com.eypasoft.euframe.user.theme.application.ActiveTheme;
import com.eypasoft.euframe.user.theme.application.ThemeService;
import com.eypasoft.euframe.user.theme.domain.ThemeSettings;
import com.eypasoft.euframe.user.growth.application.UserGrowthService;
import com.eypasoft.euframe.user.identity.application.query.UserProfileView;
import com.eypasoft.euframe.user.identity.application.port.out.ExternalAccountPersistencePort;
import com.eypasoft.euframe.user.identity.domain.IdentityAccount;
import com.eypasoft.euframe.user.identity.application.port.out.FollowQueryPort;
import com.eypasoft.euframe.user.identity.application.port.out.IdentityAccountPersistencePort;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import org.junit.jupiter.api.Test;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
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

    private final IdentityAccountPersistencePort users = mock(IdentityAccountPersistencePort.class);
    private final FollowQueryPort follows = mock(FollowQueryPort.class);
    private final UserGrowthService growth = mock(UserGrowthService.class);
    private final ExternalAccountPersistencePort externalAccounts = mock(ExternalAccountPersistencePort.class);
    private final ThemeService themes = mock(ThemeService.class);
    private final com.eypasoft.euframe.user.identity.application.port.in.ManageUserPrivacyUseCase privacySettings = defaultPrivacy();
    private final UserService service = new UserService(users, follows, mock(UserWalletService.class), growth, noDecorations(),
            themes, externalAccounts, mock(PasswordEncoder.class), mock(TokenBlacklistService.class),
            604800000L, Optional.empty(), Optional.empty(), Optional.empty(), privacySettings);

    private static com.eypasoft.euframe.user.identity.application.port.in.ManageUserPrivacyUseCase defaultPrivacy() {
        var settings = mock(com.eypasoft.euframe.user.identity.application.port.in.ManageUserPrivacyUseCase.class);
        when(settings.get(anyLong())).thenReturn(new com.eypasoft.euframe.user.identity.application.privacy.UserPrivacySettings(
                true, true, false, com.eypasoft.euframe.user.identity.application.privacy.UserPrivacySettings.ProfileVisibility.PUBLIC));
        return settings;
    }

    private static IdentityAccount sensitiveUser(Long id, String privacy) {
        IdentityAccount user = new IdentityAccount();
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
    void privateFavoriteTotalsAreOnlyIncludedForTheOwner() {
        var content = mock(com.eypasoft.euframe.user.api.UserContentStatisticsProvider.class);
        var forum = mock(com.eypasoft.euframe.user.api.UserForumStatisticsProvider.class);
        var commerce = mock(com.eypasoft.euframe.user.api.UserCommerceStatisticsProvider.class);
        var profiles = new UserService(users, follows, mock(UserWalletService.class), growth, noDecorations(),
                themes, externalAccounts, mock(PasswordEncoder.class), mock(TokenBlacklistService.class),
                604800000L, Optional.of(content), Optional.of(forum), Optional.of(commerce), privacySettings);
        when(users.findById(7L)).thenReturn(Optional.of(sensitiveUser(7L, "PUBLIC")));
        when(growth.getAccountSnapshot(7L)).thenReturn(GrowthAccountSnapshot.empty());
        when(content.getStatistics(7L, false)).thenReturn(new com.eypasoft.euframe.user.api.UserContentStatisticsProvider.UserContentStatistics(
                5, 1, 1, 1, 1, 1, 0, 10, 0, 0));
        when(content.getStatistics(7L, true)).thenReturn(new com.eypasoft.euframe.user.api.UserContentStatisticsProvider.UserContentStatistics(
                5, 1, 1, 1, 1, 1, 0, 10, 0, 8));
        when(forum.getStatistics(7L, false)).thenReturn(
                new com.eypasoft.euframe.user.api.UserForumStatisticsProvider.UserForumStatistics(2L, 0L));
        when(forum.getStatistics(7L, true)).thenReturn(
                new com.eypasoft.euframe.user.api.UserForumStatisticsProvider.UserForumStatistics(2L, 4L));
        when(commerce.favoriteProductCount(7L)).thenReturn(3L);

        var visitor = profiles.getUserProfile(7L, 99L);
        assertThat(visitor.getContentCount()).isEqualTo(5);
        assertThat(visitor.getPostCount()).isEqualTo(2);
        assertThat(visitor.getFavoriteCount()).isZero();
        assertThat(visitor.getFavoriteTopicCount()).isZero();
        assertThat(visitor.getFavoriteProductCount()).isZero();

        var owner = profiles.getUserProfile(7L, 7L);
        assertThat(owner.getPostCount()).isEqualTo(2);
        assertThat(owner.getFavoriteCount()).isEqualTo(8);
        assertThat(owner.getFavoriteTopicCount()).isEqualTo(4);
        assertThat(owner.getFavoriteProductCount()).isEqualTo(3);

        verify(content).getStatistics(7L, false);
        verify(content).getStatistics(7L, true);
        verify(forum).getStatistics(7L, false);
        verify(forum).getStatistics(7L, true);
        verify(commerce).favoriteProductCount(7L);
    }

    @Test
    void activeCreatorStorefrontMetadataIsExposedToVisitorsAndOwner() {
        var commerce = mock(com.eypasoft.euframe.user.api.UserCommerceStatisticsProvider.class);
        var profiles = new UserService(users, follows, mock(UserWalletService.class), growth, noDecorations(),
                themes, externalAccounts, mock(PasswordEncoder.class), mock(TokenBlacklistService.class),
                604800000L, Optional.empty(), Optional.empty(), Optional.of(commerce), privacySettings);
        when(users.findById(7L)).thenReturn(Optional.of(sensitiveUser(7L, "PUBLIC")));
        when(growth.getAccountSnapshot(7L)).thenReturn(GrowthAccountSnapshot.empty());
        when(commerce.publicStorefront(7L)).thenReturn(Optional.of(
                new com.eypasoft.euframe.user.api.UserCommerceStatisticsProvider.StorefrontSummary(9007199254740993L, "星光小铺", 12L)));

        UserProfileView visitor = profiles.getUserProfile(7L, 99L);
        assertThat(visitor.getStorefront()).isEqualTo(
                new UserProfileView.StorefrontSummary(9007199254740993L, "星光小铺", 12L));

        UserProfileView owner = profiles.getUserProfile(7L, 7L);
        assertThat(owner.getStorefront()).isEqualTo(
                new UserProfileView.StorefrontSummary(9007199254740993L, "星光小铺", 12L));
    }

    @Test
    void nonMerchantAndInactiveAccountsKeepStorefrontNull() {
        var commerce = mock(com.eypasoft.euframe.user.api.UserCommerceStatisticsProvider.class);
        var profiles = new UserService(users, follows, mock(UserWalletService.class), growth, noDecorations(),
                themes, externalAccounts, mock(PasswordEncoder.class), mock(TokenBlacklistService.class),
                604800000L, Optional.empty(), Optional.empty(), Optional.of(commerce), privacySettings);
        when(users.findById(7L)).thenReturn(Optional.of(sensitiveUser(7L, "PUBLIC")));
        when(growth.getAccountSnapshot(7L)).thenReturn(GrowthAccountSnapshot.empty());
        when(commerce.publicStorefront(7L)).thenReturn(Optional.empty());

        assertThat(profiles.getUserProfile(7L, 99L).getStorefront()).isNull();

        IdentityAccount banned = sensitiveUser(8L, "PUBLIC");
        banned.setStatus(AccountStatus.BANNED.code());
        when(users.findById(8L)).thenReturn(Optional.of(banned));
        when(growth.getAccountSnapshot(8L)).thenReturn(GrowthAccountSnapshot.empty());

        assertThat(profiles.getUserProfile(8L, 99L).getStorefront()).isNull();
        verify(commerce, never()).publicStorefront(8L);
    }

    @Test
    void publicProfileNeverLeaksCredentialsContactOrWalletFields() {
        when(users.findById(7L)).thenReturn(Optional.of(sensitiveUser(7L, "PUBLIC")));
        when(growth.getAccountSnapshot(7L)).thenReturn(GrowthAccountSnapshot.empty());

        UserProfileView profile = service.getUserProfile(7L, 99L);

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
        when(growth.getAccountSnapshot(7L)).thenReturn(GrowthAccountSnapshot.empty());

        UserProfileView profile = service.getUserProfile(7L, 99L);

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
            IdentityAccount user = sensitiveUser(7L, "PUBLIC");
            user.setStatus(status.code());
            when(users.findById(7L)).thenReturn(Optional.of(user));
            when(growth.getAccountSnapshot(7L)).thenReturn(GrowthAccountSnapshot.empty());

            UserProfileView profile = service.getUserProfile(7L, 99L);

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
        verify(follows, never()).profileSummary(anyLong(), any());
    }

    @Test
    void friendsProfileReusesSingleFollowSummaryWithoutDuplicateIsFollowingChecks() {
        when(users.findById(7L)).thenReturn(Optional.of(sensitiveUser(7L, "FRIENDS")));
        when(growth.getAccountSnapshot(7L)).thenReturn(GrowthAccountSnapshot.empty());
        when(follows.profileSummary(7L, 99L))
                .thenReturn(new FollowQueryPort.ProfileFollowSummary(12L, 5L, true, true));

        UserProfileView mutualView = service.getUserProfile(7L, 99L);
        assertThat(mutualView.getFollowerCount()).isEqualTo(12L);
        assertThat(mutualView.getFollowingCount()).isEqualTo(5L);
        assertThat(mutualView.isFollowed()).isTrue();
        assertThat(mutualView.getGender()).isEqualTo("FEMALE");
        assertThat(mutualView.getRace()).isEqualTo("PEGASUS");
        assertThat(mutualView.getLocation()).isEqualTo("云中城");

        when(follows.profileSummary(7L, 100L))
                .thenReturn(new FollowQueryPort.ProfileFollowSummary(12L, 5L, true, false));
        UserProfileView oneWayView = service.getUserProfile(7L, 100L);
        assertThat(oneWayView.isFollowed()).isTrue();
        assertThat(oneWayView.getGender()).isNull();
        assertThat(oneWayView.getRace()).isNull();
        assertThat(oneWayView.getLocation()).isNull();

        verify(follows, never()).isFollowing(anyLong(), anyLong());
        verify(follows, never()).followerCount(anyLong());
        verify(follows, never()).followingCount(anyLong());
    }

    @Test
    void myProfileLoadsBoundProvidersInOneQuery() {
        var wallet = mock(UserWalletService.class);
        when(wallet.getWalletSnapshot(7L)).thenReturn(new com.eypasoft.euframe.user.ledger.domain.WalletBalance(
                java.math.BigDecimal.TEN, 100L));
        var profiles = new UserService(users, follows, wallet, growth, noDecorations(),
                themes, externalAccounts, mock(PasswordEncoder.class), mock(TokenBlacklistService.class),
                604800000L, Optional.empty(), Optional.empty(), Optional.empty(), privacySettings);
        when(users.findById(7L)).thenReturn(Optional.of(sensitiveUser(7L, "PUBLIC")));
        when(growth.getAccountSnapshot(7L)).thenReturn(GrowthAccountSnapshot.empty());
        when(follows.profileSummary(7L, 7L))
                .thenReturn(new FollowQueryPort.ProfileFollowSummary(3L, 4L, false, false));
        when(externalAccounts.boundProviders(7L)).thenReturn(java.util.Set.of("QQ"));

        UserProfileView mine = profiles.getMyProfile(7L);
        assertThat(mine.isQqBound()).isTrue();
        assertThat(mine.isWxBound()).isFalse();
        verify(externalAccounts).boundProviders(7L);
        verify(externalAccounts, never()).isBound(anyLong(), any());
    }

    /** 主题是本人自己做的、只对本人生效：看自己时带上，别人看不到，也不替别人去查。 */
    @Test
    void theThemeComesOnlyWithOnesOwnProfile() {
        when(users.findById(7L)).thenReturn(Optional.of(sensitiveUser(7L, "PUBLIC")));
        when(growth.getAccountSnapshot(7L)).thenReturn(GrowthAccountSnapshot.empty());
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
        when(users.findById(1L)).thenReturn(Optional.of(sensitiveUser(1L, "PUBLIC")));
        when(follows.accountIds(eq(1L), eq(false), any())).thenReturn(PageResult.of(List.of(7L), new PageWindow(0, 20), 1));
        when(users.findAllById(List.of(7L))).thenReturn(List.of(sensitiveUser(7L, "PUBLIC")));
        when(growth.getAccountSnapshots(anyCollection()))
                .thenReturn(Map.of(7L, GrowthAccountSnapshot.empty()));

        UserProfileView item = service.getFollowers(1L, null, 1, 20).content().get(0);

        assertThat(item.getNickname()).isEqualTo("昵称7");
        assertThat(item.getUsername()).isNull();
        assertThat(item.getIpLocation()).isNull();
        assertThat(item.getEmail()).isNull();
        assertThat(item.getBalance()).isNull();
        assertThat(item.getGender()).isNull();
        assertThat(item.getLocation()).isNull();
    }

    @Test
    void followerListsHideBiographiesAndBannersOfInactiveAccounts() {
        when(users.findById(1L)).thenReturn(Optional.of(sensitiveUser(1L, "PUBLIC")));
        when(follows.accountIds(eq(1L), eq(false), any())).thenReturn(PageResult.of(List.of(7L), new PageWindow(0, 20), 1));
        for (var standing : List.of(AccountStatus.BANNED, AccountStatus.SYSTEM)) {
            var inactive = sensitiveUser(7L, "PUBLIC");
            inactive.setStatus(standing.code());
            when(users.findAllById(List.of(7L))).thenReturn(List.of(inactive));
            var profile = service.getFollowers(1L, null, 1, 20).content().getFirst();
            assertThat(profile.getStanding()).isEqualTo(standing.name());
            assertThat(profile.getNickname()).isEqualTo("昵称7");
            assertThat(profile.getBio()).isNull();
            assertThat(profile.getBanner()).isNull();
        }
    }

    /** Supplies an empty appearance for tests unrelated to decorations. */
    private static WardrobeService noDecorations() {
        WardrobeService wardrobe = mock(WardrobeService.class);
        when(wardrobe.appearanceOf(anyLong())).thenReturn(Appearance.NONE);
        return wardrobe;
    }
}
