package com.eypasoft.euframe.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 密码加密/校验配置。
 *
 * 使用 {@link WordPressPasswordEncoder} 以兼容从 WordPress + Zibll 迁移过来的历史密码：
 *   - phpass（$P$ / $H$）
 *   - WordPress 6.8+ 的 bcrypt（$wp$）
 *   - 原生 bcrypt（$2a$ / $2b$ / $2y$，本系统注册/改密后写入的格式）
 * 新注册与改密仍写入原生 bcrypt（$2a$）。
 */
@Configuration
public class PasswordConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new WordPressPasswordEncoder();
    }
}
