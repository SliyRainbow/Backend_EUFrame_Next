package com.eypasoft.euframe.config;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.jsontype.BasicPolymorphicTypeValidator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.cache.BatchStrategies;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/**
 * Redis 缓存管理器。
 *
 * 仅在 app.cache.enabled=true 时生效，与 EuframeApplication.CachingConfig 同步。
 *
 * 设计：
 *   - TTL 带随机抖动，避免同一批热点 key 同时过期造成缓存击穿
 *   - 只允许显式登记的 cacheName，拼写错误不会悄悄创建新缓存空间
 *   - 缓存写入/失效与数据库事务同步，回滚事务不会错误清缓存
 *   - value 用 Jackson JSON 序列化，可读性好；jdk 原生序列化兼容性差不可取
 *   - key 用 String 序列化，避免乱码
 *
 * 已登记的 cacheName（必须与下方 custom 映射逐一对应）：
 *   content-article          —— 公开文章详情快照（仅缓存与用户身份无关的数据）
 *   content-feed             —— 首页 / 频道列表（键含 type+sort+size+分级+分类）
 *   content-creator-ranking  —— 创作者热度榜（键含条数+分级；只靠 TTL 过期，不走 revision）
 *   recommendation-related   —— 详情页相关推荐的候选 id（键含作品+分级；只靠 TTL 过期，不走 revision）
 *   system-config            —— 站点配置
 *
 * 新增缓存必须同时在下方 custom 里登记：disableCreateOnMissingCache() 会让未登记的
 * cacheName 在运行期直接抛异常，而不是悄悄按默认 TTL 建一个新缓存空间。
 *
 * 使用方式：
 *   @Cacheable(cacheNames = "content-article", key = "#articleId")
 *   public ContentArticleDetailView getArticle(long articleId) { ... }
 *
 *   @CacheEvict(cacheNames = "content-article", key = "#articleId")
 */
@Configuration
public class RedisCacheConfig {

    @Bean
    @ConditionalOnProperty(
            name = "app.cache.enabled", havingValue = "true", matchIfMissing = true)
    public RedisCacheManager cacheManager(RedisConnectionFactory connectionFactory) {
        RedisCacheConfiguration defaultConfig = baseConfig()
                .entryTtl(jitteredTtl(Duration.ofMinutes(2), Duration.ofMinutes(5)));

        Map<String, RedisCacheConfiguration> custom = new HashMap<>();
        custom.put("content-article", baseConfig()
                .entryTtl(jitteredTtl(Duration.ofSeconds(45), Duration.ofSeconds(90))));
        custom.put("content-feed", baseConfig()
                .entryTtl(jitteredTtl(Duration.ofSeconds(20), Duration.ofSeconds(45))));
        custom.put("content-creator-ranking", baseConfig()
                .entryTtl(jitteredTtl(Duration.ofMinutes(5), Duration.ofMinutes(10))));
        custom.put("recommendation-related", baseConfig()
                .entryTtl(jitteredTtl(Duration.ofMinutes(10), Duration.ofMinutes(20))));
        custom.put("system-config", baseConfig()
                .entryTtl(jitteredTtl(Duration.ofMinutes(5), Duration.ofMinutes(10))));

        RedisCacheWriter writer = RedisCacheWriter.nonLockingRedisCacheWriter(
                connectionFactory, BatchStrategies.scan(1000)
        );
        return RedisCacheManager.RedisCacheManagerBuilder.fromCacheWriter(writer)
                .cacheDefaults(defaultConfig)
                .withInitialCacheConfigurations(custom)
                .disableCreateOnMissingCache()
                .transactionAware()
                .enableStatistics()
                .build();
    }

    @Bean
    public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory connectionFactory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);
        template.setKeySerializer(new StringRedisSerializer());
        template.setHashKeySerializer(new StringRedisSerializer());
        GenericJackson2JsonRedisSerializer values = valueSerializer();
        template.setValueSerializer(values);
        template.setHashValueSerializer(values);
        template.afterPropertiesSet();
        return template;
    }

    private RedisCacheConfiguration baseConfig() {
        return RedisCacheConfiguration.defaultCacheConfig()
                .serializeKeysWith(RedisSerializationContext.SerializationPair.fromSerializer(new StringRedisSerializer()))
                .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(valueSerializer()))
                .disableCachingNullValues()
                // 序列化契约变更时递增版本，避免新代码反序列化旧格式缓存。
                .computePrefixWith(name -> "euframe:cache:v1:" + name + ":");
    }

    private GenericJackson2JsonRedisSerializer valueSerializer() {
        ObjectMapper om = new ObjectMapper();
        om.registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
        om.registerModule(new com.fasterxml.jackson.datatype.jdk8.Jdk8Module());
        om.disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        om.setVisibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.ANY);
        // Do not trust Object as a base type. Only concrete project DTOs and the small set of
        // JDK container/value packages used by those DTOs are eligible polymorphic subtypes.
        om.activateDefaultTyping(
                BasicPolymorphicTypeValidator.builder()
                        .allowIfSubType("com.eypasoft.euframe.")
                        .allowIfSubType("java.util.")
                        .allowIfSubType("java.time.")
                        .allowIfSubType("java.math.")
                        // 装箱数值里只有 Integer / Double 是 Jackson 的「自然类型」，其余（如 DTO 里可空的
                        // Long durationMs）写出时带类型标注。不逐个放行就读不回来——而读失败只会被
                        // 缓存错误处理器记一条告警然后回源，缓存就悄悄失效了。见 RedisCacheSerializationTest。
                        .allowIfSubType(Long.class)
                        .allowIfSubType(Short.class)
                        .allowIfSubType(Byte.class)
                        .allowIfSubType(Float.class)
                        .build(),
                ObjectMapper.DefaultTyping.EVERYTHING
        );
        return new GenericJackson2JsonRedisSerializer(om);
    }

    private RedisCacheWriter.TtlFunction jitteredTtl(Duration minimum, Duration maximum) {
        long minMillis = minimum.toMillis();
        long maxMillis = maximum.toMillis();
        if (minMillis <= 0 || maxMillis < minMillis) {
            throw new IllegalArgumentException("Invalid cache TTL range");
        }
        return (key, value) -> Duration.ofMillis(
                minMillis == maxMillis
                        ? minMillis
                        : ThreadLocalRandom.current().nextLong(minMillis, maxMillis + 1)
        );
    }
}
