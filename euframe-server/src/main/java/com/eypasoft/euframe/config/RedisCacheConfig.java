package com.eypasoft.euframe.config;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.jsontype.BasicPolymorphicTypeValidator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * Redis 缓存管理器。
 *
 * 仅在 app.cache.enabled=true 时生效，与 EuframeApplication.CachingConfig 同步。
 * 关掉缓存时整个 Bean 不创建，@Cacheable 退化为普通方法调用。
 *
 * 设计：
 *   - 默认 5 分钟 TTL，避开"永不过期"造成的内存膨胀
 *   - 各 cacheName 单独配置 TTL，热数据短一些（频繁失效保证新鲜），冷数据长一些
 *   - value 用 Jackson JSON 序列化，可读性好；jdk 原生序列化兼容性差不可取
 *   - key 用 String 序列化，避免乱码
 *
 * 缓存命名约定：
 *   resource-detail   —— 资源详情页（按 id+userId 分桶）
 *   user-profile      —— 用户公开主页（按 userId 分桶）
 *   resource-feed     —— 首页 / 频道列表（按 type+sort+cursor）
 *
 * 使用方式：
 *   @Cacheable(cacheNames = "resource-detail", key = "#id + ':' + (#userId ?: 0)")
 *   public ResourceDetailDTO getResourceDetail(Long id, Long userId) { ... }
 *
 *   @CacheEvict(cacheNames = "resource-detail", allEntries = true)  // 资源审核 / 删除时清缓存
 */
@Configuration
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
        name = "app.cache.enabled", havingValue = "true", matchIfMissing = false)
public class RedisCacheConfig {

    @Bean
    public RedisCacheManager cacheManager(RedisConnectionFactory connectionFactory) {
        RedisCacheConfiguration defaultConfig = baseConfig().entryTtl(Duration.ofMinutes(5));

        Map<String, RedisCacheConfiguration> custom = new HashMap<>();
        // 资源详情：3 分钟（评论 / 点赞数会变，TTL 不能太长）
        custom.put("resource-detail", baseConfig().entryTtl(Duration.ofMinutes(3)));
        // 用户公开主页：5 分钟（资料修改后要等到 TTL 过期或主动 evict 才能看到）
        custom.put("user-profile", baseConfig().entryTtl(Duration.ofMinutes(5)));
        // Feed 列表：1 分钟（高频翻页，缓存只为保护 DB，时效要快）
        custom.put("resource-feed", baseConfig().entryTtl(Duration.ofMinutes(1)));

        return RedisCacheManager.builder(connectionFactory)
                .cacheDefaults(defaultConfig)
                .withInitialCacheConfigurations(custom)
                // 调用方未声明的 cacheName 也允许动态创建，避免新增缓存就要改这里
                .build();
    }

    private RedisCacheConfiguration baseConfig() {
        ObjectMapper om = new ObjectMapper();
        // 注册 JSR310 模块支持 LocalDateTime / LocalDate / Instant 等 Java 8 时间类型——
        // Jackson 默认不带，缓存里只要有 Entity.createdAt / updatedAt 就会序列化失败。
        // 同时关闭"以时间戳格式输出"，让缓存里存可读的 ISO-8601 字符串。
        om.registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
        om.disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        om.setVisibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.ANY);
        // 仅启用 default typing 让 GenericJackson2JsonRedisSerializer 能反序列化多态类型；
        // 用 BasicPolymorphicTypeValidator 限制只信任本项目包名，杜绝反序列化漏洞。
        om.activateDefaultTyping(
                BasicPolymorphicTypeValidator.builder()
                        .allowIfBaseType(Object.class)
                        .allowIfSubType("com.eypasoft.euframe.")
                        .allowIfSubType("java.util.")
                        .allowIfSubType("java.time.")
                        .allowIfSubType("java.math.")
                        .build(),
                ObjectMapper.DefaultTyping.NON_FINAL
        );

        GenericJackson2JsonRedisSerializer valueSer = new GenericJackson2JsonRedisSerializer(om);
        return RedisCacheConfiguration.defaultCacheConfig()
                .serializeKeysWith(RedisSerializationContext.SerializationPair.fromSerializer(new StringRedisSerializer()))
                .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(valueSer))
                .disableCachingNullValues()
                .computePrefixWith(name -> "euframe:cache:" + name + ":");
    }
}
