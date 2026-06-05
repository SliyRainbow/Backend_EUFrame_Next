package com.eypasoft.euframe.content.entity;

import com.eypasoft.euframe.user.entity.User;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;
import java.util.List;

@Data
@Entity
@Table(name = "tb_comment")
public class Comment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long resourceId;
    private Long userId;

    @Column(length = 1000)
    private String content;

    private Integer likeCount;
    private LocalDateTime createTime;

    private Long parentId;
    private Long replyToUserId;

    @Transient
    private User user;

    @Transient
    private User replyToUser;

    @Transient
    private List<Comment> children;

    // 【修改】使用 Boolean 包装类，并保留 JsonProperty
    @Transient
    @JsonProperty("isLiked")
    private Boolean isLiked;

    @PrePersist
    public void prePersist() {
        this.createTime = LocalDateTime.now();
        if(this.likeCount == null) this.likeCount = 0;
        // 默认设为 false，防止前端收到 null
        if(this.isLiked == null) this.isLiked = false;
    }
}