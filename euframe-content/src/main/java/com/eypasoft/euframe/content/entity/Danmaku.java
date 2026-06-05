package com.eypasoft.euframe.content.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "tb_danmaku")
public class Danmaku {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long resourceId;

    private Long userId;

    @Column(nullable = false)
    private String content;

    /**
     * 修正：根据报错日志 "null value in column video_time"，
     * 数据库中的列名确认为 "video_time"。
     * 因此这里必须映射到 "video_time"，而不是 "time"。
     */
    @Column(name = "video_time", nullable = false)
    private Double videoTime;

    private String color;

    private Integer mode;

    @Column(updatable = false)
    private LocalDateTime createTime;

    @PrePersist
    protected void onCreate() {
        this.createTime = LocalDateTime.now();
    }
}
