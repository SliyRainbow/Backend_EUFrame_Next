package com.eypasoft.euframe.admin.dto;

import com.eypasoft.euframe.content.api.model.ArticleVisibility;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.model.DownloadPolicy;
import com.eypasoft.euframe.content.api.model.GameArchitecture;
import com.eypasoft.euframe.content.api.model.GamePlatform;
import com.eypasoft.euframe.content.api.model.LyricsFormat;
import com.eypasoft.euframe.content.api.model.SubtitleFormat;
import com.eypasoft.euframe.user.api.IdentityAdministration;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
/**
 管理端统一 DTO 容器
 */
public class AdminDTO {
    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class DashboardStats {
        private long totalUsers;
        private long totalContents;
        private long pendingReviews;
        private long publishedContents;
        private long rejectedContents;
        private long draftContents;
        private long archivedContents;
    }

    /** 管理后台侧栏与工作台待办角标聚合投影（按操作员角色自动裁剪仅管理员可见项）。 */
    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class DashboardBadges {
        private long content;
        private long forumTopics;
        private long comments;
        private long openReports;
        private long moderatorApplications;
        private long merchantApplications;
        private long products;
        private long afterSales;
        private long refunds;
        private long withdrawals;
    }
    @Data
    @NoArgsConstructor
    public static class ReviewRequest {
        @NotBlank(message = "审核动作不能为空")
        @Pattern(regexp = "(?i)approve|reject", message = "审核动作仅支持 approve/reject")
        private String action; // "approve" or "reject"

        @Size(max = 500, message = "驳回原因最长 500 字")
        private String reason; // 驳回原因

        @Size(max = 64, message = "原因分类最长 64 字符")
        private String reasonCode;

        @Size(max = 1000, message = "内部备注最长 1000 字")
        private String note;

        @NotNull(message = "稿件版本不能为空")
        @Min(value = 0, message = "稿件版本无效")
        private Long version;
    }

    /** 下架退回、删除作品：原因分类与写给作者的原因都必填，内部备注只有审核员看得到 */
    @Data
    @NoArgsConstructor
    public static class ContentActionRequest {
        @NotBlank(message = "请选择原因分类")
        @Size(max = 64, message = "原因分类最长 64 字符")
        private String reasonCode;

        @NotBlank(message = "请填写原因")
        @Size(max = 500, message = "原因最长 500 字")
        private String reason;

        @Size(max = 1000, message = "内部备注最长 1000 字")
        private String note;

        @NotNull(message = "稿件版本不能为空")
        @Min(value = 0, message = "稿件版本无效")
        private Long version;
    }

    @Data
    @NoArgsConstructor
    public static class ReviewRevisionRequest {
        @NotBlank(message = "标题不能为空")
        @Size(max = 200, message = "标题最长 200 字")
        private String title;
        @Size(max = 500, message = "摘要最长 500 字")
        private String summary;
        @Size(max = 500_000, message = "正文内容过长")
        private String bodyHtml;
        @Positive(message = "封面素材 ID 无效")
        private Long coverAssetId;
        private ContentRating rating;
        private ArticleVisibility visibility;
        @Size(max = 30, message = "标签最多 30 个")
        private List<@NotBlank @Size(max = 60) String> tags = new ArrayList<>();
        @Size(max = 64, message = "子分类最多 64 个")
        private List<@NotNull @Positive Long> taxonomyTermIds;
        @Size(max = 200, message = "单次最多修订 200 个章节")
        private List<@NotNull @Valid ReviewChapterRevisionRequest> chapters = new ArrayList<>();
        @Size(max = 2000, message = "单次最多移除 2000 个章节")
        private List<@NotNull @Positive Long> removedChapterIds = new ArrayList<>();
        @Size(max = 2000, message = "单次最多移除 2000 个修订稿新章节")
        private List<@NotNull @Min(0) Integer> removedChapterPositions = new ArrayList<>();
        @Size(max = 200, message = "视频分集最多 200 集")
        private List<@NotNull @Valid VideoEpisodeRevisionRequest> videoEpisodes;
        @Size(max = 200, message = "音乐曲目最多 200 首")
        private List<@NotNull @Valid MusicTrackRevisionRequest> musicTracks;
        @Size(max = 200, message = "图集图片最多 200 张")
        private List<@NotNull @Valid GalleryImageRevisionRequest> galleryImages;
        @Size(max = 20, message = "游戏版本最多 20 个")
        private List<@NotNull @Valid GameReleaseRevisionRequest> gameReleases;
        @Size(max = 20, message = "游戏展示素材最多 20 项")
        private List<@NotNull @Valid GameMediaRevisionRequest> gameMedia;
        @Valid
        private GameMetadataRevisionRequest gameMetadata;
        @Valid
        private MusicMetadataRevisionRequest musicMetadata;
        @Pattern(regexp = "MASONRY|GRID|SLIDESHOW", message = "图集排版方式无效")
        private String galleryLayout;
        @Valid
        private ReviewDownloadsRequest downloads;
        @NotBlank(message = "审核员修订说明不能为空")
        @Size(max = 1000, message = "修订说明最长 1000 字")
        private String note;
        @NotNull(message = "稿件版本不能为空")
        @Min(value = 0, message = "稿件版本无效")
        private Long version;
    }

    @Data
    @NoArgsConstructor
    public static class ReviewChapterRevisionRequest {
        @Positive(message = "章节 ID 无效")
        private Long chapterId;
        @Min(value = 0, message = "章节位置序号无效")
        private Integer position;
        @NotBlank(message = "章节标题不能为空")
        @Size(max = 200, message = "章节标题最长 200 字")
        private String title;
        @Size(max = 500_000, message = "章节正文内容过长")
        private String bodyHtml;
    }

    @Data
    @NoArgsConstructor
    public static class VideoEpisodeRevisionRequest {
        @Positive(message = "视频分集 ID 无效")
        private Long episodeId;
        @NotBlank(message = "分集标题不能为空")
        @Size(max = 200, message = "分集标题最长 200 字")
        private String title;
        @Min(value = 0, message = "分集序号无效")
        private int position;
        @NotNull(message = "分集视频文件 ID 不能为空")
        @Positive(message = "分集视频文件 ID 无效")
        private Long videoAssetId;
        @Positive(message = "分集封面 ID 无效")
        private Long posterAssetId;
        @Size(max = 50, message = "单集字幕最多 50 条")
        private List<@NotNull @Valid VideoSubtitleRevisionRequest> subtitles = new ArrayList<>();
    }

    @Data
    @NoArgsConstructor
    public static class VideoSubtitleRevisionRequest {
        @Positive(message = "字幕 ID 无效")
        private Long subtitleId;
        @NotNull(message = "字幕文件 ID 不能为空")
        @Positive(message = "字幕文件 ID 无效")
        private Long assetId;
        @NotBlank(message = "字幕语言代码不能为空")
        @Size(max = 35, message = "字幕语言代码过长")
        private String languageTag;
        @Size(max = 100, message = "字幕显示名称最长 100 字")
        private String label;
        @NotNull(message = "字幕格式不能为空")
        private SubtitleFormat format;
        private boolean defaultSubtitle;
        @Min(value = 0, message = "字幕序号无效")
        private int position;
    }

    @Data
    @NoArgsConstructor
    public static class MusicTrackRevisionRequest {
        @Positive(message = "音乐曲目 ID 无效")
        private Long trackId;
        @NotBlank(message = "曲目标题不能为空")
        @Size(max = 200, message = "曲目标题最长 200 字")
        private String title;
        @Size(max = 200, message = "曲目艺人最长 200 字")
        private String artist;
        @Min(value = 1, message = "碟号无效")
        @Max(value = 1000, message = "碟号超出范围")
        private int discNumber = 1;
        @Min(value = 1, message = "曲号无效")
        @Max(value = 1000, message = "曲号超出范围")
        private int trackNumber = 1;
        @Min(value = 0, message = "曲目序号无效")
        private int position;
        @NotNull(message = "曲目音频文件 ID 不能为空")
        @Positive(message = "曲目音频文件 ID 无效")
        private Long audioAssetId;
        @Positive(message = "曲目封面 ID 无效")
        private Long coverAssetId;
        @Size(max = 20, message = "单曲歌词最多 20 条")
        private List<@NotNull @Valid MusicLyricsRevisionRequest> lyrics = new ArrayList<>();
    }

    @Data
    @NoArgsConstructor
    public static class MusicLyricsRevisionRequest {
        @Positive(message = "歌词 ID 无效")
        private Long lyricsId;
        @NotBlank(message = "歌词语言代码不能为空")
        @Size(max = 35, message = "歌词语言代码过长")
        private String languageTag;
        @NotNull(message = "歌词格式不能为空")
        private LyricsFormat format;
        @Size(max = 200_000, message = "歌词正文过长")
        private String contentText;
        @Positive(message = "歌词文件 ID 无效")
        private Long sourceAssetId;
        private int offsetMs;
        private boolean defaultLyrics = true;
    }

    @Data
    @NoArgsConstructor
    public static class GalleryImageRevisionRequest {
        @Positive(message = "图集图片 ID 无效")
        private Long imageId;
        @NotNull(message = "图片资产 ID 不能为空")
        @Positive(message = "图片资产 ID 无效")
        private Long imageAssetId;
        @Min(value = 0, message = "图片序号无效")
        private int position;
        @Size(max = 200, message = "图片标题最长 200 字")
        private String title;
        @Size(max = 1000, message = "图片说明最长 1000 字")
        private String caption;
        @Size(max = 300, message = "图片替代文本最长 300 字")
        private String altText;
    }

    @Data
    @NoArgsConstructor
    public static class GameReleaseRevisionRequest {
        @Positive(message = "游戏版本 ID 无效")
        private Long releaseId;
        @Size(max = 64, message = "版本号最长 64 字")
        private String versionName;
        private LocalDate releaseDate;
        @Size(max = 2000, message = "版本说明最长 2000 字")
        private String notes;
        @Min(value = 0, message = "版本序号无效")
        private int position;
        @Size(max = 20, message = "单个版本最多 20 个安装包")
        private List<@NotNull @Valid GamePackageRevisionRequest> packages = new ArrayList<>();
        @Size(max = 10, message = "单个版本最多 10 条网盘链接")
        private List<@NotNull @Valid GameDownloadLinkRevisionRequest> links = new ArrayList<>();
    }

    @Data
    @NoArgsConstructor
    public static class GamePackageRevisionRequest {
        @Positive(message = "安装包记录 ID 无效")
        private Long packageId;
        @NotNull(message = "安装包资产 ID 不能为空")
        @Positive(message = "安装包资产 ID 无效")
        private Long assetId;
        @Size(max = 100, message = "安装包名称最长 100 字")
        private String label;
        private GamePlatform platform;
        private GameArchitecture architecture;
        @Min(value = 0, message = "安装包序号无效")
        private int position;
    }

    @Data
    @NoArgsConstructor
    public static class GameDownloadLinkRevisionRequest {
        @Positive(message = "网盘链接 ID 无效")
        private Long linkId;
        @NotBlank(message = "网盘链接名称不能为空")
        @Size(max = 100, message = "网盘链接名称最长 100 字")
        private String label;
        @NotBlank(message = "网盘链接地址不能为空")
        @Size(max = 2048, message = "网盘链接地址过长")
        private String url;
        @Size(max = 32, message = "提取码最长 32 字")
        private String extractionCode;
        private GamePlatform platform;
        @Min(value = 0, message = "网盘链接序号无效")
        private int position;
        @NotNull(message = "网盘下载条件不能为空")
        private DownloadPolicy downloadPolicy;
    }

    @Data
    @NoArgsConstructor
    public static class GameMediaRevisionRequest {
        @NotNull(message = "展示素材 ID 不能为空")
        @Positive(message = "展示素材 ID 无效")
        private Long assetId;
        @Min(value = 0, message = "展示素材序号无效")
        private int position;
        @Size(max = 100, message = "展示素材说明最长 100 字")
        private String label;
    }

    @Data
    @NoArgsConstructor
    public static class GameMetadataRevisionRequest {
        @Size(max = 200, message = "开发团队最长 200 字")
        private String developer;
        @Size(max = 100, message = "游戏引擎最长 100 字")
        private String engine;
        private LocalDate releaseDate;
    }

    @Data
    @NoArgsConstructor
    public static class MusicMetadataRevisionRequest {
        @Size(max = 200, message = "专辑名称最长 200 字")
        private String albumTitle;
        @Size(max = 200, message = "专辑艺人最长 200 字")
        private String albumArtist;
        private LocalDate releaseDate;
    }

    @Data
    @NoArgsConstructor
    public static class ReviewDownloadsRequest {
        @Size(max = 1000, message = "下载规则最多 1000 条")
        private List<@NotNull @Valid DownloadResourceRequest> resources = new ArrayList<>();
        private DownloadPolicy ebookPolicy;
    }

    @Data
    @NoArgsConstructor
    public static class DownloadResourceRequest {
        @NotNull(message = "下载文件 ID 不能为空")
        @Positive(message = "下载文件 ID 无效")
        private Long assetId;
        @NotNull(message = "下载条件不能为空")
        private DownloadPolicy policy;
    }
    @Data
    @NoArgsConstructor
    public static class UserUpdateReq {
        @Size(min = 3, max = 30, message = "用户名长度需在 3-30 位之间")
        @Pattern(regexp = "^$|^[A-Za-z0-9_\\-]+$", message = "用户名仅支持字母、数字、下划线、短横线")
        private String username;

        @Size(min = 6, max = 100, message = "密码长度需在 6-100 位之间")
        private String password; // 仅当需要修改密码时传值

        @Pattern(regexp = "^$|^(ADMIN|USER|EDITOR|MERCHANT|VIP)$", message = "角色取值非法")
        private String role;

        @Pattern(regexp = "^$|^(ACTIVE|BANNED)$", message = "状态取值非法")
        private String status;
    }
    @Data
    @NoArgsConstructor
    public static class WalletUpdateReq {
        /**
         * 直接覆盖余额。生产环境请尽量改用"调整 delta"型 API（含 +/-）+ 写流水。
         * 用 BigDecimal 避免 Double 精度坑（0.1 + 0.2 ≠ 0.3）。
         * 上限设为 1 亿，防止误操作灌入超大金额。
         */
        @DecimalMin(value = "0.00", message = "余额不能为负")
        @DecimalMax(value = "100000000.00", message = "余额超出上限")
        @Digits(integer = 17, fraction = 2, message = "余额最多保留两位小数")
        private java.math.BigDecimal balance;

        @Min(value = 0, message = "积分不能为负")
        @Max(value = 1000000000, message = "积分超出上限")
        private Long points;

        @NotBlank(message = "操作原因必填")
        @Size(max = 500, message = "操作原因最长 500 字")
        private String reason;

        @NotBlank(message = "幂等键必填")
        @Pattern(regexp = "^[0-9a-fA-F-]{36}$", message = "幂等键格式不正确")
        private String idempotencyKey;
    }

    /**
     * 管理后台返回的用户视图——**绝对不含 password 字段**。
     *
     * 即便是 BCrypt hash 也是敏感数据：泄露后可拿去离线爆破 / 比对其他站泄露库做信用填充。
     * 所以管理员列表 / 详情接口必须用这个 DTO 而非直接返回 User entity。
     */
    @Data
    @NoArgsConstructor
    public static class AdminUserView {
        @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class)
        private Long id;
        private String username;
        private String email;
        private String phone;
        private String nickname;
        private String avatar;
        private String role;
        private Integer status;
        private BigDecimal balance;
        private Long points;
        private Integer level;
        private Long experience;
        private Instant createdAt;
        private Instant updatedAt;

        public static AdminUserView from(IdentityAdministration.AdminAccountView u) {
            AdminUserView v = new AdminUserView();
            v.id = u.id();
            v.username = u.username();
            v.email = u.email();
            v.phone = u.phone();
            v.nickname = u.nickname();
            v.avatar = u.avatar();
            v.role = u.role();
            v.status = u.status();
            v.balance = u.balance();
            v.points = u.points();
            v.level = u.level();
            v.experience = u.experience();
            v.createdAt = u.createdAt();
            v.updatedAt = u.updatedAt();
            return v;
        }
    }
}
