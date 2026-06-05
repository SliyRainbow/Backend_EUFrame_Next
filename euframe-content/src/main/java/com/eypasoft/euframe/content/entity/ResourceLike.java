package com.eypasoft.euframe.content.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "tb_resource_like", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"userId", "resourceId"}) // 防止重复点赞
})
public class ResourceLike {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long userId;
    private Long resourceId;
    private LocalDateTime createTime;

    @PrePersist
    public void prePersist() { this.createTime = LocalDateTime.now(); }
}
