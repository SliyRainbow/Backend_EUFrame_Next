package com.eypasoft.euframe.user.growth.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(schema = "growth", name = "level_rule")
public class LevelRule {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false)
    private Integer level; // 等级 (1, 2, 3...)

    @Column(nullable = false)
    private Integer minExp; // 达到该等级所需的最低经验

    private String name; // 等级称号 (如: 筑基期)
    private String icon; // 图标 URL

    // 特权配置 (JSON字符串，预留给前端解析)
    @Column(columnDefinition = "TEXT")
    private String privileges;
}
