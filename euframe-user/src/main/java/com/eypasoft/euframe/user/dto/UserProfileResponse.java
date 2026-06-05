package com.eypasoft.euframe.user.dto;

import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

@Data
public class UserProfileResponse {
    private Long id;
    private String nickname;
    private String avatar;
    private String banner;
    private String bio;
    private String ipLocation;
    private String role;
    private LocalDateTime createdAt;

    private Integer level;
    private Integer experience;

    private String username;
    private String email;
    private String phone;
    private String qqId;
    private BigDecimal balance;
    private Integer points;

    // 资料卡字段
    private LocalDate birthday;
    private String gender;
    private String race;
    private String privacy;
    private String location;

    // 三方绑定状态（不暴露 openid 本身）
    private boolean qqBound;
    private boolean wxBound;

    // 内容统计 Map
    private Map<String, Long> stats;

    // === 关键修复：改名为 followed，避开 Jackson 序列化 Bug ===
    private boolean followed;

    private long followerCount;
    private long followingCount;
    private long likeCount;

    private long resourceCount;
    private long postCount;
    private long productCount;
    private long topicCount;
    private long commentCount;
    private long favoriteCount;

    // 内容细分：分别是 video/music/gallery/game/article 这五类已发布资源的数量。
    // 注意 resourceCount = videoCount + musicCount + galleryCount + gameCount + articleCount，
    // 不含 postCount（动态单独计）；前端用细分字段做"我的视频/我的图集"等具体卡片，
    // 用 resourceCount 做"作品总数"概括。
    private long videoCount;
    private long musicCount;
    private long galleryCount;
    private long gameCount;
    private long articleCount;
}