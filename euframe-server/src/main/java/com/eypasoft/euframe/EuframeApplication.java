package com.eypasoft.euframe;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

@SpringBootApplication
@EnableJpaAuditing
public class EuframeApplication {

    public static void main(String[] args) {
        SpringApplication.run(EuframeApplication.class, args);
    }

    /**
     * 缓存开关：默认关闭。打开方式：在 application.yml 或 dev profile 里加
     *   app.cache.enabled: true
     * 关闭时 @Cacheable / @CacheEvict 全部退化为普通方法调用，相当于这一层不存在；
     * 出问题（序列化 / 反序列化 / Redis 连不上等）时立刻关掉就能恢复业务。
     */
    @Configuration
    @EnableCaching
    @ConditionalOnProperty(name = "app.cache.enabled", havingValue = "true", matchIfMissing = false)
    static class CachingConfig {
    }

}