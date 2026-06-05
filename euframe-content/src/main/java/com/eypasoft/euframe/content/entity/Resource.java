package com.eypasoft.euframe.content.entity;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Data
@Entity
@Table(name = "tb_resource")
public class Resource {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long authorId;

    private String title;

    // TEXT 类型，存储大量 HTML
    @Column(columnDefinition = "TEXT")
    private String content;

    private String summary;

    // 【修改点】改为 TEXT 类型，容纳超长签名链接
    @Column(columnDefinition = "TEXT")
    private String coverUrl;

    private String type;   // VIDEO, GAME...
    private String rating; // E, T, M
    private Long topicId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private List<String> tags;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> extraAttrs;

    private BigDecimal price;
    private Integer status; // 1: Published

    private Integer viewCount;
    private Integer likeCount;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    @PrePersist
    public void prePersist() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
        if(this.viewCount == null) this.viewCount = 0;
        if(this.status == null) this.status = 1;
        if(this.price == null) this.price = BigDecimal.ZERO;
    }
}
