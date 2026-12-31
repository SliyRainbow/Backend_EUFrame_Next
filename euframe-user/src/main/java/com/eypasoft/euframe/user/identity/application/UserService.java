package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.utils.AvatarUrlNormalizer;
import com.eypasoft.euframe.security.TokenBlacklistService;
import com.eypasoft.euframe.user.api.AccountStatus;
import com.eypasoft.euframe.user.api.UserCommerceStatisticsProvider;
import com.eypasoft.euframe.user.api.UserContentStatisticsProvider;
import com.eypasoft.euframe.user.api.UserForumStatisticsProvider;
import com.eypasoft.euframe.user.decoration.application.WardrobeService;
import com.eypasoft.euframe.user.growth.application.port.in.UserGrowthUseCase;
import com.eypasoft.euframe.user.growth.application.query.GrowthAccountSnapshot;
import com.eypasoft.euframe.user.identity.application.command.UpdateProfileCommand;
import com.eypasoft.euframe.user.identity.application.port.in.ManageUserPrivacyUseCase;
import com.eypasoft.euframe.user.identity.application.port.in.UserProfileUseCase;
import com.eypasoft.euframe.user.identity.application.port.out.ExternalAccountPersistencePort;
import com.eypasoft.euframe.user.identity.application.port.out.FollowQueryPort;
import com.eypasoft.euframe.user.identity.application.port.out.IdentityAccountPersistencePort;
import com.eypasoft.euframe.user.identity.application.query.UserProfileView;
import com.eypasoft.euframe.user.identity.domain.IdentityAccount;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import com.eypasoft.euframe.user.ledger.domain.WalletBalance;
import com.eypasoft.euframe.user.ledger.domain.WalletHistoryEntry;
import com.eypasoft.euframe.user.theme.application.ThemeService;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

@Service
public class UserService implements UserProfileUseCase {

    private static final java.util.regex.Pattern USERNAME_CHARS =
            java.util.regex.Pattern.compile("^[A-Za-z0-9_\\-]+$");

    private final IdentityAccountPersistencePort accounts;
    private final FollowQueryPort follows;
    private final UserWalletService walletService;
    private final UserGrowthUseCase growthService;
    private final WardrobeService wardrobeService;
    private final ThemeService themeService;
    private final ExternalAccountPersistencePort externalAccounts;
    private final PasswordEncoder passwordEncoder;
    private final TokenBlacklistService tokenBlacklist;

    /** JWT 最长寿命，对齐 JwtUtil 里 generateToken 的 expirationTime；用作 user-cutoff 的 TTL */
    private final long jwtMaxLifeMs;
    private final Optional<UserContentStatisticsProvider> contentStatisticsProvider;
    private final Optional<UserForumStatisticsProvider> forumStatisticsProvider;
    private final Optional<UserCommerceStatisticsProvider> commerceStatisticsProvider;
    private final ManageUserPrivacyUseCase privacySettings;
    private final com.eypasoft.euframe.common.service.RuntimeSettingsProvider runtimeSettings;
    private final TransactionOperations transactions;

    public UserService(
            IdentityAccountPersistencePort accounts,
            FollowQueryPort follows,
            UserWalletService walletService,
            UserGrowthUseCase growthService,
            WardrobeService wardrobeService,
            ThemeService themeService,
            ExternalAccountPersistencePort externalAccounts,
            PasswordEncoder passwordEncoder,
            TokenBlacklistService tokenBlacklist,
            long jwtMaxLifeMs,
            Optional<UserContentStatisticsProvider> contentStatisticsProvider,
            Optional<UserForumStatisticsProvider> forumStatisticsProvider,
            Optional<UserCommerceStatisticsProvider> commerceStatisticsProvider,
            ManageUserPrivacyUseCase privacySettings
    ) {
        this(accounts, follows, walletService, growthService, wardrobeService, themeService, externalAccounts,
                passwordEncoder, tokenBlacklist, jwtMaxLifeMs, contentStatisticsProvider, forumStatisticsProvider,
                commerceStatisticsProvider, privacySettings,
                com.eypasoft.euframe.common.service.RuntimeSettingsProvider.DEFAULTS,
                TransactionOperations.withoutTransaction());
    }

    public UserService(
            IdentityAccountPersistencePort accounts,
            FollowQueryPort follows,
            UserWalletService walletService,
            UserGrowthUseCase growthService,
            WardrobeService wardrobeService,
            ThemeService themeService,
            ExternalAccountPersistencePort externalAccounts,
            PasswordEncoder passwordEncoder,
            TokenBlacklistService tokenBlacklist,
            long jwtMaxLifeMs,
            Optional<UserContentStatisticsProvider> contentStatisticsProvider,
            Optional<UserForumStatisticsProvider> forumStatisticsProvider,
            Optional<UserCommerceStatisticsProvider> commerceStatisticsProvider,
            ManageUserPrivacyUseCase privacySettings,
            com.eypasoft.euframe.common.service.RuntimeSettingsProvider runtimeSettings
    ) {
        this(accounts, follows, walletService, growthService, wardrobeService, themeService, externalAccounts,
                passwordEncoder, tokenBlacklist, jwtMaxLifeMs, contentStatisticsProvider, forumStatisticsProvider,
                commerceStatisticsProvider, privacySettings, runtimeSettings,
                TransactionOperations.withoutTransaction());
    }

    @Autowired
    public UserService(
            IdentityAccountPersistencePort accounts,
            FollowQueryPort follows,
            UserWalletService walletService,
            UserGrowthUseCase growthService,
            WardrobeService wardrobeService,
            ThemeService themeService,
            ExternalAccountPersistencePort externalAccounts,
            PasswordEncoder passwordEncoder,
            TokenBlacklistService tokenBlacklist,
            @Value("${jwt.expiration}") long jwtMaxLifeMs,
            Optional<UserContentStatisticsProvider> contentStatisticsProvider,
            Optional<UserForumStatisticsProvider> forumStatisticsProvider,
            Optional<UserCommerceStatisticsProvider> commerceStatisticsProvider,
            ManageUserPrivacyUseCase privacySettings,
            com.eypasoft.euframe.common.service.RuntimeSettingsProvider runtimeSettings,
            TransactionOperations transactions
    ) {
        this.accounts = accounts;
        this.follows = follows;
        this.walletService = walletService;
        this.growthService = growthService;
        this.wardrobeService = wardrobeService;
        this.themeService = themeService;
        this.externalAccounts = externalAccounts;
        this.passwordEncoder = passwordEncoder;
        this.tokenBlacklist = tokenBlacklist;
        this.jwtMaxLifeMs = jwtMaxLifeMs;
        this.contentStatisticsProvider = contentStatisticsProvider;
        this.forumStatisticsProvider = forumStatisticsProvider;
        this.commerceStatisticsProvider = commerceStatisticsProvider;
        this.privacySettings = privacySettings;
        this.runtimeSettings = runtimeSettings == null
                ? com.eypasoft.euframe.common.service.RuntimeSettingsProvider.DEFAULTS
                : runtimeSettings;
        this.transactions = transactions == null ? TransactionOperations.withoutTransaction() : transactions;
    }


    private IdentityAccount getById(Long id) {
        return accounts.findById(id).orElse(null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    @Override
    public UserProfileView getMyProfile(Long userId) {
        IdentityAccount user = getById(userId);
        if (user == null) return null;
        UserProfileView resp = profileOf(user, userId);
        resp.setUsername(user.getUsername());
        resp.setEmail(user.getEmail());
        resp.setPhone(user.getPhone());
        resp.setQqId(user.getQqId());
        WalletBalance wallet = walletService.getWalletSnapshot(userId);
        resp.setBalance(wallet.balance());
        resp.setPoints(wallet.points());
        // 资料卡字段
        resp.setBirthday(user.getBirthday());
        resp.setGender(user.getGender());
        resp.setRace(user.getRace());
        resp.setPrivacy(user.getPrivacy());
        resp.setLocation(user.getLocation());
        // 三方绑定状态
        Set<String> boundProviders = externalAccounts.boundProviders(userId);
        resp.setQqBound(boundProviders != null && boundProviders.contains("QQ"));
        resp.setWxBound(boundProviders != null && boundProviders.contains("WECHAT"));
        return resp;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    @Override
    public UserProfileView getUserProfile(Long targetUserId, Long currentUserId) {
        IdentityAccount user = getById(targetUserId);
        if (user == null) return null;
        return profileOf(user, currentUserId);
    }

    private UserProfileView profileOf(IdentityAccount user, Long currentUserId) {
        Long targetUserId = user.getId();
        UserProfileView resp = toPublicProfile(user, growthService.getAccountSnapshot(targetUserId));
        AccountStatus status = AccountStatus.of(user.getStatus());
        if (status != AccountStatus.ACTIVE) return resp;

        // 隐私三档：
        //   PUBLIC   —— 资料卡字段全部对登录/匿名用户可见
        //   FRIENDS  —— 仅"双向关注（互关）"用户可见（本人 + 互关者，其他人当作 PRIVATE）
        //   PRIVATE  —— 仅本人可见，其他人一律隐藏
        String privacy = user.getPrivacy() == null ? "PUBLIC" : user.getPrivacy();
        boolean isSelf = currentUserId != null && currentUserId.equals(targetUserId);
        var disclosure = privacySettings.get(targetUserId);
        resp.setFollowingListVisible(isSelf || disclosure.followingListPublic());
        resp.setFollowerListVisible(isSelf || disclosure.followerListPublic());
        if (user.getBirthday() != null && (isSelf || disclosure.birthdayPublic())) {
            resp.setBirthdayMonthDay(user.getBirthday().format(java.time.format.DateTimeFormatter.ofPattern("MM-dd")));
        }
        FollowQueryPort.ProfileFollowSummary followSummary = follows.profileSummary(targetUserId, currentUserId);
        if (followSummary == null) {
            followSummary = FollowQueryPort.ProfileFollowSummary.EMPTY;
        }
        boolean profileVisible;
        if ("PUBLIC".equals(privacy) || isSelf) {
            profileVisible = true;
        } else if ("FRIENDS".equals(privacy)) {
            profileVisible = currentUserId != null && followSummary.isMutual();
        } else {
            profileVisible = false; // PRIVATE 或未知值兜底
        }
        if (profileVisible) {
            resp.setGender(user.getGender());
            resp.setRace(user.getRace());
            resp.setLocation(user.getLocation());
        }

        // 装扮（头像框与头衔）谁都看得见；主题是本人自己做的、只对本人生效，只在本人看自己时下发
        resp.setDecorations(wardrobeService.appearanceOf(targetUserId));
        if (isSelf) resp.setTheme(themeService.activeThemeOf(targetUserId).orElse(null));

        // 基础计数
        resp.setFollowerCount(followSummary.followerCount());
        resp.setFollowingCount(followSummary.followingCount());
        resp.setFollowed(followSummary.viewerFollowsTarget());

        if (contentStatisticsProvider.isPresent()) {
            UserContentStatisticsProvider.UserContentStatistics stats =
                    contentStatisticsProvider.get().getStatistics(targetUserId, isSelf);
            resp.setContentCount(stats.contentCount());
            resp.setVideoCount(stats.videoCount());
            resp.setMusicCount(stats.musicCount());
            resp.setGalleryCount(stats.galleryCount());
            resp.setGameCount(stats.gameCount());
            resp.setLiteratureCount(stats.literatureCount());
            resp.setPostCount(stats.postCount());
            resp.setLikeCount(stats.receivedLikeCount());
            resp.setCommentCount(stats.commentCount());
            if (isSelf) resp.setFavoriteCount(stats.favoriteCount());
        }
        // 帖子数以论坛域为准（content 的 POST 类型是历史遗留，个人主页帖子 tab 已接论坛）
        forumStatisticsProvider.ifPresent(provider -> {
            UserForumStatisticsProvider.UserForumStatistics forumStats =
                    provider.getStatistics(targetUserId, isSelf);
            if (forumStats != null) {
                resp.setPostCount(forumStats.publishedTopicCount());
                if (isSelf) resp.setFavoriteTopicCount(forumStats.favoriteTopicCount());
            }
        });
        // 未装配商城统计服务时，资料页的收藏商品数使用默认值 0，公开店铺摘要为空。
        commerceStatisticsProvider.ifPresent(provider -> {
            if (isSelf) resp.setFavoriteProductCount(provider.favoriteProductCount(targetUserId));
            Optional<UserCommerceStatisticsProvider.StorefrontSummary> storefront =
                    provider.publicStorefront(targetUserId);
            if (storefront != null) {
                storefront.ifPresent(summary -> resp.setStorefront(new UserProfileView.StorefrontSummary(
                        summary.merchantId(), summary.shopName(), summary.activeProductCount())));
            }
        });
        return resp;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    @Override
    public PageResult<UserProfileView> getFollowers(Long userId, Long viewerId, int page, int size) {
        return socialProfiles(userId, viewerId, page, size, false);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    @Override
    public PageResult<UserProfileView> getFollowing(Long userId, Long viewerId, int page, int size) {
        return socialProfiles(userId, viewerId, page, size, true);
    }

    private PageResult<UserProfileView> socialProfiles(Long userId, Long viewerId, int page, int size, boolean following) {
        requireSocialListAccess(userId, viewerId, following);
        PageWindow window = new PageWindow(Math.max(0, page - 1), Math.max(1, Math.min(size, 100)));
        PageResult<Long> relations = follows.accountIds(userId, following, window);
        if (relations.empty()) return PageResult.of(java.util.List.of(), window, relations.totalElements());
        Map<Long, IdentityAccount> userMap = accounts.findAllById(relations.content()).stream()
                .collect(Collectors.toMap(IdentityAccount::getId, user -> user));
        Map<Long, GrowthAccountSnapshot> growthMap = growthService.getAccountSnapshots(relations.content());
        return relations.map(id -> toPublicProfile(userMap.get(id), growthOf(growthMap, userMap.get(id))));
    }

    /** 成长账户缺失（历史遗留账号）时退回等级 1 / 经验 0，与单查路径的兜底一致。 */
    private static GrowthAccountSnapshot growthOf(
            Map<Long, GrowthAccountSnapshot> snapshots, IdentityAccount user) {
        return snapshots.getOrDefault(user.getId(), GrowthAccountSnapshot.empty());
    }

    private void requireSocialListAccess(Long userId, Long viewerId, boolean following) {
        IdentityAccount target = getById(userId);
        if (target == null || AccountStatus.of(target.getStatus()) != AccountStatus.ACTIVE) {
            throw new BusinessException(404, "用户不存在");
        }
        if (userId.equals(viewerId)) return;
        var settings = privacySettings.get(userId);
        if (!(following ? settings.followingListPublic() : settings.followerListPublic())) {
            throw new BusinessException(403, following ? "该用户未公开关注列表" : "该用户未公开粉丝列表");
        }
    }

    /**
     * 显式构造公开资料的基础投影，不复制账号凭据、财务信息或完整生日。
     * 社交资料与生日月日由调用方按隐私设置补充；非正常账号不展示简介和横幅。
     */
    private static UserProfileView toPublicProfile(IdentityAccount user, GrowthAccountSnapshot growth) {
        UserProfileView resp = new UserProfileView();
        resp.setId(user.getId());
        resp.setNickname(user.getNickname());
        resp.setAvatar(AvatarUrlNormalizer.normalizeForResponse(user.getAvatar()));
        AccountStatus status = AccountStatus.of(user.getStatus());
        resp.setStanding(status.name());
        if (status == AccountStatus.ACTIVE) {
            resp.setBanner(AvatarUrlNormalizer.normalizeForResponse(user.getBanner()));
            resp.setBio(user.getBio());
        }
        resp.setRole(user.getRole());
        resp.setCreatedAt(user.getCreatedAt());
        resp.setLevel(growth.level());
        resp.setExperience(growth.experience());
        return resp;
    }

    @Override
    public UserProfileView updateProfile(Long userId, UpdateProfileCommand dto) {
        boolean changingPassword = dto.newPassword() != null && !dto.newPassword().isEmpty();
        String encodedNewPassword = null;
        String verifiedOldPasswordHash = null;
        if (changingPassword) {
            IdentityAccount snapshot = accounts.findById(userId).orElseGet(() -> accounts.lockById(userId).orElse(null));
            if (snapshot == null) throw new BusinessException(404, "用户不存在");
            if (dto.oldPassword() == null || !passwordEncoder.matches(dto.oldPassword(), snapshot.getPassword())) {
                throw new BusinessException("原密码错误");
            }
            PasswordPolicy.requireAcceptable(dto.newPassword(), snapshot.getUsername(), runtimeSettings.passwordMinLength());
            verifiedOldPasswordHash = snapshot.getPassword();
            encodedNewPassword = passwordEncoder.encode(dto.newPassword());
        }

        final String expectedHash = verifiedOldPasswordHash;
        final String nextPasswordHash = encodedNewPassword;
        Boolean shouldRevokeTokens = transactions.execute(tx -> {
            IdentityAccount user = accounts.lockById(userId).orElse(null);
            if (user == null) throw new BusinessException(404, "用户不存在");
            boolean revoke = false;
            var matcher = com.eypasoft.euframe.common.utils.SensitiveWordMatcher.of(runtimeSettings);
            if (dto.username() != null && !dto.username().isBlank()) {
                String nextUsername = dto.username().strip();
                if (!nextUsername.equals(user.getUsername())) {
                    if (!runtimeSettings.allowChangeUsername()) {
                        throw new BusinessException(403, "user.username_change_disabled", "当前不允许修改用户名");
                    }
                    int minLength = Math.max(3, Math.min(20, runtimeSettings.usernameMinLength()));
                    if (nextUsername.length() < minLength || nextUsername.length() > 30
                            || !USERNAME_CHARS.matcher(nextUsername).matches()) {
                        throw new BusinessException("用户名仅支持字母、数字、下划线、短横线，长度 " + minLength + "–30");
                    }
                    matcher.requireClean(nextUsername, "用户名");
                    if (!nextUsername.equalsIgnoreCase(user.getUsername()) && accounts.existsByUsername(nextUsername)) {
                        throw new BusinessException(409, "用户名已被占用");
                    }
                    user.setUsername(nextUsername);
                }
            }
            if (dto.nickname() != null) {
                matcher.requireClean(dto.nickname(), "昵称");
                user.setNickname(dto.nickname());
            }
            if (dto.avatar() != null) user.setAvatar(AvatarUrlNormalizer.normalizeForWrite(dto.avatar()));
            if (dto.banner() != null) user.setBanner(AvatarUrlNormalizer.normalizeForWrite(dto.banner()));
            if (dto.bio() != null) {
                matcher.requireClean(dto.bio(), "个人简介");
                user.setBio(dto.bio());
            }
            if (dto.qqId() != null) user.setQqId(dto.qqId());
            if (dto.birthday() != null) user.setBirthday(dto.birthday());
            if (dto.gender() != null) user.setGender(dto.gender());
            if (dto.race() != null) user.setRace(dto.race());
            if (dto.privacy() != null) user.setPrivacy(dto.privacy());
            if (dto.location() != null) user.setLocation(dto.location());
            if (changingPassword) {
                if (!java.util.Objects.equals(expectedHash, user.getPassword())) {
                    throw new BusinessException(409, "密码状态已变更，请重新输入当前密码");
                }
                user.setPassword(nextPasswordHash);
                user.bumpTokenVersion();
                revoke = true;
            }
            try {
                accounts.save(user);
            } catch (DataIntegrityViolationException exception) {
                throw new BusinessException(409, "用户名或邮箱已被占用");
            }
            return revoke;
        });

        if (Boolean.TRUE.equals(shouldRevokeTokens)) {
            tokenBlacklist.revokeUserBefore(userId, jwtMaxLifeMs);
        }
        return getMyProfile(userId);
    }

    @Override
    public PageResult<WalletHistoryEntry> getWalletHistory(Long userId, String type, int page, int size) {
        return walletService.getHistory(userId, type, page, size);
    }
}
