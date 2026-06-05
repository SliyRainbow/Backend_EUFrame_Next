package com.eypasoft.euframe.content.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "tb_resource_file")
public class ResourceFile {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long resourceId; // 关联主表

    private String fileName;

    @Column(columnDefinition = "TEXT")
    private String fileUrl;

    private Long fileSize;
    private String fileType;
    private Integer sortOrder;

    private LocalDateTime createdAt;

    @PrePersist
    public void prePersist() {
        this.createdAt = LocalDateTime.now();
    }
}
