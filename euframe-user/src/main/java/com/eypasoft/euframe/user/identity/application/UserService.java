package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.user.api.AccountStatus;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import com.eypasoft.euframe.user.growth.application.UserGrowthService;
import com.eypasoft.euframe.user.decoration.application.WardrobeService;
import com.eypasoft.euframe.user.theme.application.ThemeService;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.user.api.UserCommerceStatisticsProvider;
import com.eypasoft.euframe.user.api.UserContentStatisticsProvider;
import com.eypasoft.euframe.user.api.UserForumStatisticsProvider;
import com.eypasoft.euframe.common.utils.AvatarUrlNormalizer;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.UserProfileResponse;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.UserUpdateDTO;
import com.eypasoft.euframe.user.ledger.domain.WalletHistoryEntry;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.User;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.UserFollow;
import com.eypasoft.euframe.user.ledger.domain.WalletBalance;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.ExternalAccountRepository;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.UserFollowRepository;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
public class UserService {

    private final UserRepository userRepository;
    private final UserFollowRepository followRepository;
    private final UserWalletService walletService;
    private final UserGrowthService growthService;
    private final WardrobeService wardrobeService;
    private final ThemeService themeService;
    private final ExternalAccountRepository externalAccountRepository;
    private final PasswordEncoder passwordEncoder;
    private final TokenBlacklistService tokenBlacklist;

    /** JWT 最长寿命，对齐 JwtUtil 里 generateToken 的 expirationTime；用作 user-cutoff 的 TTL */
    private final long jwtMaxLifeMs;
    private final Optional<UserContentStatisticsProvider> contentStatisticsProvider;
    private final Optional<UserForumStatisticsProvider> forumStatisticsProvider;
    private final Optional<UserCommerceStatisticsProvider> commerceStatisticsProvider;

    public UserService(
            UserRepository userRepository,
            UserFollowRepository followRepository,
            UserWalletService walletService,
            UserGrowthService growthService,
            WardrobeService wardrobeService,
            ThemeService themeService,
            ExternalAccountRepository externalAccountRepository,
            PasswordEncoder passwordEncoder,
            TokenBlacklistService tokenBlacklist,
            @Value("${jwt.expiration}") long jwtMaxLifeMs,
            Optional<UserContentStatisticsProvider> contentStatisticsProvider,
            Optional<UserForumStatisticsProvider> forumStatisticsProvider,
            Optional<UserCommerceStatisticsProvider> commerceStatisticsProvider
    ) {
        this.userRepository = userRepository;
        this.followRepository = followRepository;
        this.walletService = walletService;
        this.growthService = growthService;
        this.wardrobeService = wardrobeService;
        this.themeService = themeService;
        this.externalAccountRepository = externalAccountRepository;
        this.passwordEncoder = passwordEncoder;
        this.tokenBlacklist = tokenBlacklist;
        this.jwtMaxLifeMs = jwtMaxLifeMs;
        this.contentStatisticsProvider = contentStatisticsProvider;
        this.forumStatisticsProvider = forumStatisticsProvider;
        this.commerceStatisticsProvider = commerceStatisticsProvider;
    }


    @Transactional(readOnly = true)
    public User findByUsername(String username) {
        return userRepository.findByUsername(username).orElse(null);
    }

    @Transactional(readOnly = true)
    public User getById(Long id) {
        return userRepository.findById(id).orElse(null);
    }

    @Transactional(readOnly = true)
    public boolean isFollowing(Long followerId, Long followingId) {
        if (followerId == null || followingId == null) return false;
        return followRepository.existsByFollowerIdAndFollowingId(followerId, followingId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public UserProfileResponse getMyProfile(Long userId) {
        User user = getById(userId);
        if (user == null) return null;
        UserProfileResponse resp = this.getUserProfile(userId, userId);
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
        resp.setQqBound(externalAccountRepository.existsByUserIdAndProvider(userId, "QQ"));
        resp.setWxBound(externalAccountRepository.existsByUserIdAndProvider(userId, "WECHAT"));
        return resp;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public UserProfileResponse getUserProfile(Long targetUserId, Long currentUserId) {
        User user = getById(targetUserId);
        if (user == null) return null;

        UserProfileResponse resp = toPublicProfile(user, growthService.getAccountSnapshot(targetUserId));
        AccountStatus status = AccountStatus.of(user.getStatus());
        resp.setStanding(status.name());
        // 封禁账号与系统占位账号没有公开主页：只留名字和头像（它们还挂在评论、楼层上，要认得出是谁），
        // 简介与横幅不下发——封禁账号自己写的东西本来就要屏蔽，占位账号不对应真人；资料卡、计数、关注也就无从谈起
        if (status != AccountStatus.ACTIVE) {
            resp.setBio(null);
            resp.setBanner(null);
            return resp;
        }

        // 隐私三档：
        //   PUBLIC   —— 资料卡字段全部对登录/匿名用户可见
        //   FRIENDS  —— 仅"双向关注（互关）"用户可见（本人 + 互关者，其他人当作 PRIVATE）
        //   PRIVATE  —— 仅本人可见，其他人一律隐藏
        String privacy = user.getPrivacy() == null ? "PUBLIC" : user.getPrivacy();
        boolean isSelf = currentUserId != null && currentUserId.equals(targetUserId);
        boolean profileVisible;
        if ("PUBLIC".equals(privacy) || isSelf) {
            profileVisible = true;
        } else if ("FRIENDS".equals(privacy)) {
            profileVisible = currentUserId != null && areMutualFollowers(currentUserId, targetUserId);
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
        long fCount = followRepository.countByFollowingId(targetUserId);
        long fingCount = followRepository.countByFollowerId(targetUserId);
        resp.setFollowerCount(fCount);
        resp.setFollowingCount(fingCount);

        // 重点：计算关注状态
        boolean isFollowing = false;
        if (currentUserId != null && !currentUserId.equals(targetUserId)) {
            isFollowing = followRepository.existsByFollowerIdAndFollowingId(currentUserId, targetUserId);
        }
        resp.setFollowed(isFollowing);

        if (contentStatisticsProvider.isPresent()) {
            UserContentStatisticsProvider.UserContentStatistics stats =
                    contentStatisticsProvider.get().getStatistics(targetUserId);
            resp.setContentCount(stats.contentCount());
            resp.setVideoCount(stats.videoCount());
            resp.setMusicCount(stats.musicCount());
            resp.setGalleryCount(stats.galleryCount());
            resp.setGameCount(stats.gameCount());
            resp.setLiteratureCount(stats.literatureCount());
            resp.setPostCount(stats.postCount());
            resp.setLikeCount(stats.receivedLikeCount());
            resp.setCommentCount(stats.commentCount());
            resp.setFavoriteCount(stats.favoriteCount());
        }
        // 帖子数以论坛域为准（content 的 POST 类型是历史遗留，个人主页帖子 tab 已接论坛）
        forumStatisticsProvider.ifPresent(provider -> {
            resp.setPostCount(provider.publishedTopicCount(targetUserId));
            resp.setFavoriteTopicCount(provider.favoriteTopicCount(targetUserId));
        });
        // 商城可以整个不部署（Optional），此时收藏商品数保持 0 而不是让资料接口挂掉
        commerceStatisticsProvider.ifPresent(provider ->
                resp.setFavoriteProductCount(provider.favoriteProductCount(targetUserId)));
        return resp;
    }

    // 【修改点】改为返回 Page
    @Transactional(readOnly = true)
    public PageResult<UserProfileResponse> getFollowers(Long userId, int page, int size) {
        Pageable pageable = PageRequest.of(
                Math.max(0, page - 1),
                Math.max(1, Math.min(size, 100)),
                Sort.Direction.DESC,
                "id"
        );
        Page<UserFollow> follows = followRepository.findByFollowingId(userId, pageable);

        if (follows.isEmpty()) return PageResult.empty(pageable.getPageNumber(), pageable.getPageSize());

        List<Long> followerIds = follows.getContent().stream()
                .map(UserFollow::getFollowerId)
                .collect(Collectors.toList());

        Map<Long, User> userMap = userRepository.findAllById(followerIds).stream()
                .collect(Collectors.toMap(User::getId, u -> u));
        // 成长信息按整页一次性取，避免每行一次 findById（一页 100 人曾产生 101 次查询）
        Map<Long, UserGrowthService.GrowthAccountSnapshot> growthMap =
                growthService.getAccountSnapshots(followerIds);

        Page<UserProfileResponse> profiles = follows.map(f -> {
            User u = userMap.get(f.getFollowerId());
            return u != null ? mapUserToSimpleProfile(u, growthOf(growthMap, u)) : null;
        });
        return toPageResult(profiles);
    }

    // 【修改点】改为返回 Page
    @Transactional(readOnly = true)
    public PageResult<UserProfileResponse> getFollowing(Long userId, int page, int size) {
        Pageable pageable = PageRequest.of(
                Math.max(0, page - 1),
                Math.max(1, Math.min(size, 100)),
                Sort.Direction.DESC,
                "id"
        );
        Page<UserFollow> follows = followRepository.findByFollowerId(userId, pageable);

        if (follows.isEmpty()) return PageResult.empty(pageable.getPageNumber(), pageable.getPageSize());

        List<Long> followingIds = follows.getContent().stream()
                .map(UserFollow::getFollowingId)
                .collect(Collectors.toList());

        Map<Long, User> userMap = userRepository.findAllById(followingIds).stream()
                .collect(Collectors.toMap(User::getId, u -> u));
        // 同 getFollowers：成长信息整页批量取，不要逐行查
        Map<Long, UserGrowthService.GrowthAccountSnapshot> growthMap =
                growthService.getAccountSnapshots(followingIds);

        Page<UserProfileResponse> profiles = follows.map(f -> {
            User u = userMap.get(f.getFollowingId());
            return u != null ? mapUserToSimpleProfile(u, growthOf(growthMap, u)) : null;
        });
        return toPageResult(profiles);
    }

    /** 成长账户缺失（历史遗留账号）时退回等级 1 / 经验 0，与单查路径的兜底一致。 */
    private static UserGrowthService.GrowthAccountSnapshot growthOf(
            Map<Long, UserGrowthService.GrowthAccountSnapshot> snapshots, User user) {
        return snapshots.getOrDefault(user.getId(), UserGrowthService.GrowthAccountSnapshot.empty());
    }

    /**
     * 公开资料的显式投影（B22）：只映射对他人可见的字段，实体与 DTO 以后同增字段也不会被缺省复制。
     * 一律不下发：username、email、phone、qqId、balance、points、birthday、privacy、ipLocation
     * （按 IP 推算的归属地，比 location 更敏感）与三方绑定状态；gender/race/location 由调用方按隐私档位补。
     */
    private static UserProfileResponse toPublicProfile(User user, UserGrowthService.GrowthAccountSnapshot growth) {
        UserProfileResponse resp = new UserProfileResponse();
        resp.setId(user.getId());
        resp.setNickname(user.getNickname());
        resp.setAvatar(AvatarUrlNormalizer.normalizeForResponse(user.getAvatar()));
        resp.setBanner(user.getBanner());
        resp.setBio(user.getBio());
        resp.setRole(user.getRole());
        resp.setCreatedAt(user.getCreatedAt());
        resp.setLevel(growth.level());
        resp.setExperience(growth.experience());
        return resp;
    }

    private UserProfileResponse mapUserToSimpleProfile(User user, UserGrowthService.GrowthAccountSnapshot growth) {
        return toPublicProfile(user, growth);
    }

    @Transactional
    public UserProfileResponse updateProfile(Long userId, UserUpdateDTO dto) {
        User user = getById(userId);
        if (user == null) throw new BusinessException("用户不存在");
        if (dto.getNickname() != null) user.setNickname(dto.getNickname());
        if (dto.getAvatar() != null) user.setAvatar(AvatarUrlNormalizer.normalizeForWrite(dto.getAvatar()));
        if (dto.getBanner() != null) user.setBanner(dto.getBanner());
        if (dto.getBio() != null) user.setBio(dto.getBio());
        if (dto.getQqId() != null) user.setQqId(dto.getQqId());
        // 邮箱不在这里改：它能用来找回密码，换邮箱要验证新地址并输当前密码（AccountEmailService）
        if (dto.getBirthday() != null) user.setBirthday(dto.getBirthday());
        if (dto.getGender() != null) user.setGender(dto.getGender());
        if (dto.getRace() != null) user.setRace(dto.getRace());
        if (dto.getPrivacy() != null) user.setPrivacy(dto.getPrivacy());
        if (dto.getLocation() != null) user.setLocation(dto.getLocation());
        if (dto.getNewPassword() != null && !dto.getNewPassword().isEmpty()) {
            if (dto.getOldPassword() == null || !passwordEncoder.matches(dto.getOldPassword(), user.getPassword())) {
                throw new BusinessException("原密码错误");
            }
            PasswordPolicy.requireAcceptable(dto.getNewPassword(), user.getUsername());
            user.setPassword(passwordEncoder.encode(dto.getNewPassword()));
            user.bumpTokenVersion();
            // 写一条 user-level cutoff，filter 会拒绝该用户在改密前签发的所有 token：
            // 包含其它端正在使用的旧 cookie / 移动端缓存 token / 之前导出的 ws ticket。
            // 单条 jti 黑名单只能干掉当前会话，user-cutoff 才是"全端踢下线"。
            tokenBlacklist.revokeUserBefore(userId, jwtMaxLifeMs);
        }
        try {
            userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException exception) {
            throw new BusinessException(409, "用户名或邮箱已被占用");
        }
        // 用 getMyProfile 复用脱敏逻辑，避免直接 return user 把 password hash 等敏感字段
        // 暴露给前端（这正是原 #6 / #13 的来源）。
        return getMyProfile(userId);
    }

    public PageResult<WalletHistoryEntry> getWalletHistory(Long userId, String type, int page, int size) {
        return walletService.getHistory(userId, type, page, size);
    }

    private static <T> PageResult<T> toPageResult(Page<T> page) {
        return new PageResult<>(
                page.getContent(), page.getTotalElements(), page.getTotalPages(), page.getNumber(),
                page.getSize(), page.isFirst(), page.isLast(), page.isEmpty(), page.getNumberOfElements()
        );
    }

    /**
     * 双向关注判定：A 关注 B 且 B 关注 A 才算"互关"。FRIENDS 隐私级别专用。
     * 用两次 exists 查询而不是 join，因为 followRepository 已有这个索引覆盖的方法、
     * 且 FRIENDS 隐私是相对低频路径，没必要新增 join 查询方法。
     */
    private boolean areMutualFollowers(Long a, Long b) {
        if (a == null || b == null || a.equals(b)) return false;
        return followRepository.existsByFollowerIdAndFollowingId(a, b)
                && followRepository.existsByFollowerIdAndFollowingId(b, a);
    }
}
