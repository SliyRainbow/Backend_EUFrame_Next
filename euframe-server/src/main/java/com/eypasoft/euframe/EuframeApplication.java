package com.eypasoft.euframe;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.Cache;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.Map;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableJpaAuditing
@EnableScheduling
public class EuframeApplication {

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(EuframeApplication.class);
        Map<String, Object> localDefaults = LocalEnvironmentDefaults.load(EuframeApplication.class);
        if (!localDefaults.isEmpty()) {
            application.setDefaultProperties(localDefaults);
        }
        application.run(args);
    }

    /**
     * 业务缓存默认启用；可用 APP_CACHE_ENABLED=false 做紧急降级。
     * Redis 缓存异常只影响命中率，不能让公开内容读取和后台配置读取整体不可用。
     */
    @Configuration
    @EnableCaching(proxyTargetClass = true, order = org.springframework.core.Ordered.LOWEST_PRECEDENCE - 1)
    @ConditionalOnProperty(name = "app.cache.enabled", havingValue = "true", matchIfMissing = true)
    static class CachingConfig implements CachingConfigurer {
        private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(CachingConfig.class);

        @Override
        public CacheErrorHandler errorHandler() {
            return new CacheErrorHandler() {
                @Override
                public void handleCacheGetError(RuntimeException exception, Cache cache, Object key) {
                    warn("read", exception, cache, key);
                }

                @Override
                public void handleCachePutError(RuntimeException exception, Cache cache, Object key, Object value) {
                    warn("write", exception, cache, key);
                }

                @Override
                public void handleCacheEvictError(RuntimeException exception, Cache cache, Object key) {
                    warn("evict", exception, cache, key);
                }

                @Override
                public void handleCacheClearError(RuntimeException exception, Cache cache) {
                    warn("clear", exception, cache, "*");
                }

                private void warn(String operation, RuntimeException exception, Cache cache, Object key) {
                    log.warn("Cache {} failed: cache={}, key={}; falling back to source",
                            operation, cache.getName(), key, exception);
                }
            };
        }
    }

}
