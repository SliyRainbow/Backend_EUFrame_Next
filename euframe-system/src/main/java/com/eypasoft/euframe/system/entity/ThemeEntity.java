package com.eypasoft.euframe.system.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.io.Serializable;
import java.time.Instant;

@Getter
@Setter
@Entity
@Table(schema = "system", name = "theme")
@EntityListeners(AuditingEntityListener.class)
public class ThemeEntity implements Serializable {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(length = 100)
    private String author;

    @Column(name = "author_id")
    private Long authorId;

    @Column(length = 500)
    private String description;

    @Column(name = "preview_color", length = 32)
    private String previewColor;

    @Column(name = "is_public", columnDefinition = "boolean default false")
    private Boolean isPublic;

    @Column(name = "allow_fork", columnDefinition = "boolean default true")
    private Boolean allowFork;

    @Column(name = "fork_from_id", length = 64)
    private String forkFromId;

    @Column(name = "tokens_json", columnDefinition = "TEXT")
    private String tokensJson;

    @Column(columnDefinition = "int default 1")
    private Integer status;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
