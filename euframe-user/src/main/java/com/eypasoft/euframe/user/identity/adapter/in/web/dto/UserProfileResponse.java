package com.eypasoft.euframe.user.identity.adapter.in.web.dto;

import com.eypasoft.euframe.user.decoration.application.Appearance;
import com.eypasoft.euframe.user.theme.application.ActiveTheme;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Instant;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;

@Data
public class UserProfileResponse {
    @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class)
    private Long id;
    /**
     * 账号状态（AccountStatus 的名字）：ACTIVE 以外是封禁（BANNED）或系统占位（SYSTEM）账号，
     * 这时只下发名字、头像与等级，没有简介、横幅、资料卡与计数。
     */
    private String standing;
    private String nickname;
    private String avatar;
    private String banner;
    private String bio;
    private String ipLocation;
    private String role;
    private Instant createdAt;

    private Integer level;
    private Long experience;

    /**
     * 穿着的装扮（头像框、头衔）。封禁与系统占位账号没有这一项。
     */
    private Appearance decorations;

    /**
     * 本人正在用的主题，只在本人看自己时有：服务端渲染首屏时就套上。没做过、停用着为空。
     */
    private ActiveTheme theme;

    private String username;
    private String email;
    private String phone;
    private String qqId;
    @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class)
    private BigDecimal balance;
    @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class)
    private Long points;

    // 资料卡字段
    private LocalDate birthday;
    /** Birthday month/day permitted for this viewer; birth year is never part of the public projection. */
    private String birthdayMonthDay;
    private String gender;
    private String race;
    private String privacy;
    private String location;

    // 三方绑定状态（不暴露 openid 本身）
    private boolean qqBound;
    private boolean wxBound;

    /** Whether the requesting viewer follows this account. */
    private boolean followed;

    private long followerCount;
    private long followingCount;
    private boolean followerListVisible;
    private boolean followingListVisible;
    private long likeCount;

    private long contentCount;
    private long postCount;
    private long commentCount;

    // 三种收藏各自独立下发，不在后端合成一个总数：
    // 展示层可能要总数（账户中心的统计行），也可能要分项（收藏列表的分类 tab），
    // 只给总数就把分项信息丢了，只给总数与分项两份又会有对不上的风险。
    /** 收藏的作品数（collection.*）。 */
    private long favoriteCount;
    /** 收藏的论坛帖子数（forum.topic_favorite）。 */
    private long favoriteTopicCount;
    /** 收藏的商品数（commerce.product_favorite）。 */
    private long favoriteProductCount;

    // 内容细分：分别是 video/music/gallery/game/literature 五类已发布内容的数量。
    // contentCount 是上述类型的总和，论坛帖子由 postCount 单独统计。
    private long videoCount;
    private long musicCount;
    private long galleryCount;
    private long gameCount;
    private long literatureCount;

    /** 创作者当前对外开放营业的店铺摘要；未开店或店铺未公开营业时为空。 */
    private StorefrontSummary storefront;

    public record StorefrontSummary(String merchantId, String shopName, long activeProductCount) {
        public static StorefrontSummary from(
                com.eypasoft.euframe.user.identity.application.query.UserProfileView.StorefrontSummary view) {
            if (view == null) return null;
            return new StorefrontSummary(Long.toString(view.merchantId()), view.shopName(), view.activeProductCount());
        }
    }

    public static UserProfileResponse from(com.eypasoft.euframe.user.identity.application.query.UserProfileView view) {
        if (view == null) return null;
        UserProfileResponse response = new UserProfileResponse();
        response.setId(view.getId());
        response.setStanding(view.getStanding());
        response.setNickname(view.getNickname());
        response.setAvatar(view.getAvatar());
        response.setBanner(view.getBanner());
        response.setBio(view.getBio());
        response.setIpLocation(view.getIpLocation());
        response.setRole(view.getRole());
        response.setCreatedAt(view.getCreatedAt());
        response.setLevel(view.getLevel());
        response.setExperience(view.getExperience());
        response.setDecorations(view.getDecorations());
        response.setTheme(view.getTheme());
        response.setUsername(view.getUsername());
        response.setEmail(view.getEmail());
        response.setPhone(view.getPhone());
        response.setQqId(view.getQqId());
        response.setBalance(view.getBalance());
        response.setPoints(view.getPoints());
        response.setBirthday(view.getBirthday());
        response.setBirthdayMonthDay(view.getBirthdayMonthDay());
        response.setGender(view.getGender());
        response.setRace(view.getRace());
        response.setPrivacy(view.getPrivacy());
        response.setLocation(view.getLocation());
        response.setQqBound(view.isQqBound());
        response.setWxBound(view.isWxBound());
        response.setFollowed(view.isFollowed());
        response.setFollowerCount(view.getFollowerCount());
        response.setFollowingCount(view.getFollowingCount());
        response.setFollowerListVisible(view.isFollowerListVisible());
        response.setFollowingListVisible(view.isFollowingListVisible());
        response.setLikeCount(view.getLikeCount());
        response.setContentCount(view.getContentCount());
        response.setPostCount(view.getPostCount());
        response.setCommentCount(view.getCommentCount());
        response.setFavoriteCount(view.getFavoriteCount());
        response.setFavoriteTopicCount(view.getFavoriteTopicCount());
        response.setFavoriteProductCount(view.getFavoriteProductCount());
        response.setVideoCount(view.getVideoCount());
        response.setMusicCount(view.getMusicCount());
        response.setGalleryCount(view.getGalleryCount());
        response.setGameCount(view.getGameCount());
        response.setLiteratureCount(view.getLiteratureCount());
        response.setStorefront(StorefrontSummary.from(view.getStorefront()));
        return response;
    }
}
