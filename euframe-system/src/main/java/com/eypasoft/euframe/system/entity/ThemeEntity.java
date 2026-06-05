package com.eypasoft.euframe.system.entity;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.GenericGenerator;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.io.Serializable;

@Data
@Entity
@Table(name = "sys_theme")
@EntityListeners(AuditingEntityListener.class)
public class ThemeEntity implements Serializable {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 100)
    private String name;

    // [FIX] 改为 TEXT，彻底解决长度溢出
    @Column(columnDefinition = "TEXT")
    private String author;

    @Column(length = 500)
    private String description;

    @Column(name = "preview_color", length = 32)
    private String previewColor;

    // === 权限控制 ===
    @Column(name = "is_public", columnDefinition = "boolean default false")
    private Boolean isPublic;

    @Column(name = "allow_fork", columnDefinition = "boolean default true")
    private Boolean allowFork;

    // [FIX] 改为 TEXT，彻底解决长度溢出
    @Column(name = "fork_from_id", columnDefinition = "TEXT")
    private String forkFromId;

    // === 配置数据 (TEXT) ===
    @Column(name = "tokens_json", columnDefinition = "TEXT")
    private String tokensJson;

    @Column(name = "custom_css_light", columnDefinition = "TEXT")
    private String customCssLight;

    @Column(name = "custom_js_light", columnDefinition = "TEXT")
    private String customJsLight;

    @Column(name = "custom_html_light", columnDefinition = "TEXT")
    private String customHtmlLight;

    @Column(name = "custom_css_dark", columnDefinition = "TEXT")
    private String customCssDark;

    @Column(name = "custom_js_dark", columnDefinition = "TEXT")
    private String customJsDark;

    @Column(name = "custom_html_dark", columnDefinition = "TEXT")
    private String customHtmlDark;

    @Column(columnDefinition = "int default 1")
    private Integer status;

    @CreatedDate
    @Column(name = "create_time", updatable = false)
    private Long createTime;

    @LastModifiedDate
    @Column(name = "update_time")
    private Long updateTime;
}
