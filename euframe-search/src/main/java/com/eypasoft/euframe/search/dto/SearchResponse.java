package com.eypasoft.euframe.search.dto;

import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.forum.application.query.ForumSearchView;
import lombok.AllArgsConstructor;
import lombok.Data;

import java.time.Instant;
import java.util.List;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;

@Data
public class SearchResponse {
    private List<String> suggestions;
    private List<ContentItemView> musics;
    private List<ContentItemView> videos;
    private List<ContentItemView> galleries;
    private List<ContentItemView> literatures;
    private List<ContentItemView> games;
    private List<ForumSearchView.Item> topics;
    private List<SearchUserView> users;

    private long musicCount;
    private long videoCount;
    private long galleryCount;
    private long literatureCount;
    private long gameCount;
    private long topicCount;
    private long userCount;

    @Data
    @AllArgsConstructor
    public static class SearchUserView {
        @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class)
        private Long id;
        private String nickname;
        private String username;
        private String avatar;
        private String bio;
        private Integer level;
    }

    /** Self-contained search card projection; avoids one profile query per card. */
    public record ContentItemView(
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) long id,
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) long authorId,
            String authorNickname,
            String authorAvatar,
            String title,
            String summary,
            String coverUrl,
            ArticleType type,
            ContentRating rating,
            List<String> tags,
            long viewCount,
            long likeCount,
            Instant createdAt,
            Instant updatedAt,
            Integer coverWidth,
            Integer coverHeight,
            com.eypasoft.euframe.content.application.query.ContentFeedView.PreviewView preview,
            long commentCount,
            long favoriteCount,
            Instant publishedAt
    ) {
        public ContentItemView { tags = List.copyOf(tags); }
    }
}
