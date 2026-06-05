package com.eypasoft.euframe.user.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.user.dto.UserProfileResponse;
import com.eypasoft.euframe.user.dto.UserUpdateDTO;
import com.eypasoft.euframe.user.entity.User;
import com.eypasoft.euframe.user.entity.UserFollow;
import com.eypasoft.euframe.user.entity.UserTransaction;
import com.eypasoft.euframe.user.repository.UserFollowRepository;
import com.eypasoft.euframe.user.repository.UserRepository;
import com.eypasoft.euframe.user.repository.UserTransactionRepository;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Primary;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@Primary
public class UserService implements IUserService {

    @Autowired
    private UserRepository userRepository;
    @Autowired
    private UserFollowRepository followRepository;
    @Autowired
    private UserTransactionRepository transactionRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private TokenBlacklistService tokenBlacklist;

    /** JWT 最长寿命，对齐 JwtUtil 里 generateToken 的 expirationTime；用作 user-cutoff 的 TTL */
    @Value("${jwt.expiration}")
    private long jwtMaxLifeMs;

    @Autowired(required = false)
    private ContentStatProvider contentStatProvider;


    @Override
    public User findByUsername(String username) {
        return userRepository.findByUsername(username).orElse(null);
    }

    @Override
    public User getById(Long id) {
        return userRepository.findById(id).orElse(null);
    }

    @Override
    public boolean isFollowing(Long followerId, Long followingId) {
        if (followerId == null || followingId == null) return false;
        return followRepository.existsByFollowerIdAndFollowingId(followerId, followingId);
    }

    public UserProfileResponse getMyProfile(Long userId) {
        User user = getById(userId);
        if (user == null) return null;
        UserProfileResponse resp = this.getUserProfile(userId, userId);
        resp.setUsername(user.getUsername());
        resp.setEmail(user.getEmail());
        resp.setPhone(user.getPhone());
        resp.setQqId(user.getQqId());
        resp.setBalance(user.getBalance());
        resp.setPoints(user.getPoints());
        // 资料卡字段
        resp.setBirthday(user.getBirthday());
        resp.setGender(user.getGender());
        resp.setRace(user.getRace());
        resp.setPrivacy(user.getPrivacy());
        resp.setLocation(user.getLocation());
        // 三方绑定状态
        resp.setQqBound(user.getQqOpenid() != null && !user.getQqOpenid().isEmpty());
        resp.setWxBound(user.getWxOpenid() != null && !user.getWxOpenid().isEmpty());
        return resp;
    }

    public UserProfileResponse getUserProfile(Long targetUserId, Long currentUserId) {
        User user = getById(targetUserId);
        if (user == null) return null;

        UserProfileResponse resp = new UserProfileResponse();
        BeanUtils.copyProperties(user, resp);

        // 脱敏
        resp.setBalance(null);
        resp.setPoints(null);
        resp.setEmail(null);
        resp.setPhone(null);
        resp.setQqId(null);
        // 资料卡：私密字段不下发；可见字段按 privacy 控制
        resp.setBirthday(null);
        // ipLocation 是后台根据 IP 推算的归属地——比 location 字段更敏感（可定位到地区运营商），
        // 一律不向他人暴露。仅本人 /api/users/me 才看到（getMyProfile 不会经过这里）。
        resp.setIpLocation(null);
        // 隐私三档：
        //   PUBLIC   —— 资料卡字段全部对登录/匿名用户可见
        //   FRIENDS  —— 仅"双向关注（互关）"用户可见（本人 + 互关者，其他人当作 PRIVATE）
        //   PRIVATE  —— 仅本人可见，其他人一律隐藏
        // 先按隐私级别判定能否看资料卡，能看就保留 gender/race/location，不能看就 null 化。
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
        if (!profileVisible) {
            resp.setGender(null);
            resp.setRace(null);
            resp.setLocation(null);
        }
        // 不向外暴露 privacy 与三方绑定状态
        resp.setPrivacy(null);
        resp.setQqBound(false);
        resp.setWxBound(false);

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

        // 装载内容统计
        Map<String, Long> stats = new HashMap<>();
        if (contentStatProvider != null) {
            stats.putAll(contentStatProvider.getUserContentStats(targetUserId));
        }
        // 同时也把关注状态和计数塞进 stats，给前端双重保险
        stats.put("followerCount", fCount);
        stats.put("followingCount", fingCount);
        stats.put("followed", isFollowing ? 1L : 0L);

        // 把 stats Map 的关键计数同步到 DTO 平铺字段——前端绑模板时直接读 profile.resourceCount 比
        // 读 profile.stats?.resourceCount 干净。两条通道都保留是历史决定（双重保险）。
        // statOrZero 在 key 缺失时兜底 0，不会因后端某一项算挂导致整张 stats 卡崩。
        resp.setResourceCount(statOrZero(stats, "resourceCount"));
        resp.setVideoCount(statOrZero(stats, "videoCount"));
        resp.setMusicCount(statOrZero(stats, "musicCount"));
        resp.setGalleryCount(statOrZero(stats, "galleryCount"));
        resp.setGameCount(statOrZero(stats, "gameCount"));
        resp.setArticleCount(statOrZero(stats, "articleCount"));
        resp.setPostCount(statOrZero(stats, "postCount"));
        resp.setLikeCount(statOrZero(stats, "likeCount"));
        resp.setCommentCount(statOrZero(stats, "commentCount"));
        resp.setFavoriteCount(statOrZero(stats, "favoriteCount"));
        // productCount / topicCount 后端尚未实现，DTO 字段保留为 0，前端按 0 显示
        resp.setProductCount(0L);
        resp.setTopicCount(0L);

        resp.setStats(stats);
        return resp;
    }

    private static long statOrZero(Map<String, Long> stats, String key) {
        Long v = stats.get(key);
        return v == null ? 0L : v;
    }

    // 【修改点】改为返回 Page
    public Page<UserProfileResponse> getFollowers(Long userId, int page, int size) {
        Pageable pageable = PageRequest.of(page - 1, size, Sort.Direction.DESC, "id");
        Page<UserFollow> follows = followRepository.findByFollowingId(userId, pageable);

        if (follows.isEmpty()) return Page.empty(pageable);

        List<Long> followerIds = follows.getContent().stream()
                .map(UserFollow::getFollowerId)
                .collect(Collectors.toList());

        Map<Long, User> userMap = userRepository.findAllById(followerIds).stream()
                .collect(Collectors.toMap(User::getId, u -> u));

        return follows.map(f -> {
            User u = userMap.get(f.getFollowerId());
            return u != null ? mapUserToSimpleProfile(u) : null;
        });
    }

    // 【修改点】改为返回 Page
    public Page<UserProfileResponse> getFollowing(Long userId, int page, int size) {
        Pageable pageable = PageRequest.of(page - 1, size, Sort.Direction.DESC, "id");
        Page<UserFollow> follows = followRepository.findByFollowerId(userId, pageable);

        if (follows.isEmpty()) return Page.empty(pageable);

        List<Long> followingIds = follows.getContent().stream()
                .map(UserFollow::getFollowingId)
                .collect(Collectors.toList());

        Map<Long, User> userMap = userRepository.findAllById(followingIds).stream()
                .collect(Collectors.toMap(User::getId, u -> u));

        return follows.map(f -> {
            User u = userMap.get(f.getFollowingId());
            return u != null ? mapUserToSimpleProfile(u) : null;
        });
    }

    private UserProfileResponse mapUserToSimpleProfile(User user) {
        UserProfileResponse resp = new UserProfileResponse();
        BeanUtils.copyProperties(user, resp);
        resp.setBalance(null);
        resp.setPoints(null);
        resp.setEmail(null);
        resp.setPhone(null);
        resp.setQqId(null);
        resp.setBirthday(null);
        resp.setPrivacy(null);
        return resp;
    }

    @Transactional
    public UserProfileResponse updateProfile(Long userId, UserUpdateDTO dto) {
        User user = getById(userId);
        if (user == null) throw new BusinessException("用户不存在");
        if (dto.getNickname() != null) user.setNickname(dto.getNickname());
        if (dto.getAvatar() != null) user.setAvatar(dto.getAvatar());
        if (dto.getBanner() != null) user.setBanner(dto.getBanner());
        if (dto.getBio() != null) user.setBio(dto.getBio());
        if (dto.getQqId() != null) user.setQqId(dto.getQqId());
        if (dto.getEmail() != null) user.setEmail(dto.getEmail());
        if (dto.getBirthday() != null) user.setBirthday(dto.getBirthday());
        if (dto.getGender() != null) user.setGender(dto.getGender());
        if (dto.getRace() != null) user.setRace(dto.getRace());
        if (dto.getPrivacy() != null) user.setPrivacy(dto.getPrivacy());
        if (dto.getLocation() != null) user.setLocation(dto.getLocation());
        if (dto.getNewPassword() != null && !dto.getNewPassword().isEmpty()) {
            if (dto.getOldPassword() == null || !passwordEncoder.matches(dto.getOldPassword(), user.getPassword())) {
                throw new BusinessException("原密码错误");
            }
            user.setPassword(passwordEncoder.encode(dto.getNewPassword()));
            // 写一条 user-level cutoff，filter 会拒绝该用户在改密前签发的所有 token：
            // 包含其它端正在使用的旧 cookie / 移动端缓存 token / 之前导出的 ws ticket。
            // 单条 jti 黑名单只能干掉当前会话，user-cutoff 才是"全端踢下线"。
            tokenBlacklist.revokeUserBefore(userId, jwtMaxLifeMs);
        }
        userRepository.save(user);
        // 用 getMyProfile 复用脱敏逻辑，避免直接 return user 把 password hash 等敏感字段
        // 暴露给前端（这正是原 #6 / #13 的来源）。
        return getMyProfile(userId);
    }

    @Transactional
    public boolean followUser(Long currentUserId, Long targetUserId) {
        if (currentUserId.equals(targetUserId)) throw new BusinessException("不能关注自己");
        // 先尝试删——deleteByFollowerIdAndFollowingId 是幂等的，不存在时返回 0。
        // 这样我们用"删了几行"判断"之前是否已关注"，避开 check-then-act：
        //   原写法：existsByX → 分支 save / delete，两个并发请求可能同时 exists=false 都 save,
        //   即便有唯一约束兜底，也会有一个抛 DataIntegrityViolation 而非业务期望。
        //
        // 新写法：先尝试删，删了则代表"已关注"分支执行完毕，直接返回；
        //         没删到则做 save，用 try/catch 兜住 DataIntegrityViolation —— 在并发下可能
        //         有另一线程刚 save 完，唯一约束抛错时把它吞掉视为"已关注"成功，符合用户语义。
        //
        // 返回值为操作完成后的关注状态：true=已关注，false=已取消，给前端 toggle 按钮做 SoT。
        long deleted = followRepository.deleteByFollowerIdAndFollowingIdReturning(currentUserId, targetUserId);
        if (deleted > 0) return false;

        UserFollow follow = new UserFollow();
        follow.setFollowerId(currentUserId);
        follow.setFollowingId(targetUserId);
        try {
            followRepository.save(follow);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            // 并发下另一请求已 save 完，唯一约束触发——视为关注成功，吞掉异常。
        }
        return true;
    }

    public List<UserTransaction> getWalletHistory(Long userId, String type) {
        return transactionRepository.findByUserIdAndTypeOrderByCreateTimeDesc(userId, type);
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
