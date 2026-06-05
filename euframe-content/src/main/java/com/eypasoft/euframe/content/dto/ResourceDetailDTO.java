package com.eypasoft.euframe.content.dto;

import com.eypasoft.euframe.content.entity.Resource;
import com.eypasoft.euframe.content.entity.ResourceFile;
import lombok.Data;
import java.util.List;

@Data
public class ResourceDetailDTO {
    private Resource resource;
    private List<ResourceFile> files;
    private AuthorInfo author;
    /** 当前登录用户对该资源的交互状态：是否点赞 / 是否收藏。 */
    private boolean liked;
    private boolean collected;
    /** 评论数（公开统计），用于详情页头部 "0 评论" 的徽标 */
    private long commentCount;
    /** 收藏数（公开统计），用于操作栏收藏按钮的计数显示 */
    private long favoriteCount;

    @Data
    public static class AuthorInfo {
        private Long id;
        private String nickname;
        private String username;
        private String avatar;
        /** 个人简介。原 DTO 没有，前端硬靠 extraAttrs 拼接，永远拿到 fallback 文本 */
        private String bio;
        /** 个人主页横幅；可能为 null */
        private String banner;
        /** 等级，跟 UserProfile.level 同步 */
        private Integer level;
        /** 当前登录用户是否已关注该作者。null/匿名访问时一律 false */
        private Boolean isFollowing;
        /** 作者发布的视频数 / 关注数 / 粉丝数。给作者卡片那 3 列统计用 */
        private long videoCount;
        private long followingCount;
        private long followerCount;
    }
}
