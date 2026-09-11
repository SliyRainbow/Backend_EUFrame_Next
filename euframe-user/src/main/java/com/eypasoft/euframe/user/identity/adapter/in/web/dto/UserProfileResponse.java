package com.eypasoft.euframe.user.identity.adapter.in.web.dto;

import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Instant;

@Data
public class UserProfileResponse {
    private Long id;
    private String nickname;
    private String avatar;
    private String banner;
    private String bio;
    private String ipLocation;
    private String role;
    private Instant createdAt;

    private Integer level;
    private Long experience;

    private String username;
    private String email;
    private String phone;
    private String qqId;
    private BigDecimal balance;
    private Long points;

    // 资料卡字段
    private LocalDate birthday;
    private String gender;
    private String race;
    private String privacy;
    private String location;

    // 三方绑定状态（不暴露 openid 本身）
    private boolean qqBound;
    private boolean wxBound;

    // === 关键修复：改名为 followed，避开 Jackson 序列化 Bug ===
    private boolean followed;

    private long followerCount;
    private long followingCount;
    private long likeCount;

    private long contentCount;
    private long postCount;
    private long commentCount;
    private long favoriteCount;

    // 内容细分：分别是 video/music/gallery/game/literature 五类已发布内容的数量。
    // contentCount 是上述类型的总和，不包含未来 Forum 模块中的帖子。
    private long videoCount;
    private long musicCount;
    private long galleryCount;
    private long gameCount;
    private long literatureCount;
}
