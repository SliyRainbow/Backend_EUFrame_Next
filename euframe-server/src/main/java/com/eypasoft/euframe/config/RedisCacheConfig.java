package com.eypasoft.euframe.config;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.BatchStrategies;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import tools.jackson.core.TreeNode;
import tools.jackson.databind.DefaultTyping;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator;
import tools.jackson.databind.jsontype.PolymorphicTypeValidator;
import tools.jackson.databind.jsontype.TypeResolverBuilder;
import tools.jackson.databind.jsontype.impl.DefaultTypeResolverBuilder;

import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Redis 缓存配置，仅在 {@code app.cache.enabled=true} 时启用。
 *
 * <p>缓存名称与 TTL 在本类集中登记，禁止隐式创建缓存。过期时间加入随机抖动，
 * 写入与失效操作随数据库事务提交。键使用字符串，值使用受限的 JSON 序列化。</p>
 *
 * <p>共享缓存仅保存与查看者身份无关的数据；分级、分类等查询条件必须纳入缓存键。</p>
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
        custom.put("content-tag-statistics", baseConfig()
                .entryTtl(jitteredTtl(Duration.ofMinutes(5), Duration.ofMinutes(10))));
        custom.put("content-taxonomy", baseConfig()
                .entryTtl(jitteredTtl(Duration.ofMinutes(5), Duration.ofMinutes(10))));
        custom.put("recommendation-related", baseConfig()
                .entryTtl(jitteredTtl(Duration.ofMinutes(10), Duration.ofMinutes(20))));
        custom.put("search-trending", baseConfig()
                .entryTtl(jitteredTtl(Duration.ofMinutes(5), Duration.ofMinutes(10))));
        custom.put("system-config", baseConfig()
                .entryTtl(jitteredTtl(Duration.ofMinutes(5), Duration.ofMinutes(10))));
        custom.put("growth-rules", baseConfig()
                .entryTtl(jitteredTtl(Duration.ofMinutes(5), Duration.ofMinutes(10))));
        custom.put("commerce-product-category", baseConfig()
                .entryTtl(jitteredTtl(Duration.ofMinutes(5), Duration.ofMinutes(10))));

        RedisCacheWriter writer = RedisCacheWriter.create(connectionFactory, configurer -> configurer
                .batchStrategy(BatchStrategies.scan(1000))
                .immediateWrites());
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
        GenericJacksonJsonRedisSerializer values = valueSerializer();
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
                .computePrefixWith(name -> "euframe:cache:v2:" + name + ":");
    }

    private GenericJacksonJsonRedisSerializer valueSerializer() {
        // Do not trust Object as a base type. Only concrete project DTOs and the small set of
        // JDK container/value packages used by those DTOs are eligible polymorphic subtypes.
        PolymorphicTypeValidator typeValidator = BasicPolymorphicTypeValidator.builder()
                .allowIfSubType("com.eypasoft.euframe.")
                .allowIfSubType("java.util.")
                .allowIfSubType("java.time.")
                .allowIfSubType("java.math.")
                // 显式允许可空数值字段的序列化类型，保持缓存写入与读取兼容。
                .allowIfSubType(Long.class)
                .allowIfSubType(Short.class)
                .allowIfSubType(Byte.class)
                .allowIfSubType(Float.class)
                .build();
        TypeResolverBuilder<?> typeResolver = new CacheTypeResolverBuilder(typeValidator);
        JsonMapper mapper = JsonMapper.builder()
                .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                .changeDefaultVisibility(vc -> vc.withVisibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.ANY))
                .setDefaultTyping(typeResolver)
                .build();
        return new GenericJacksonJsonRedisSerializer(mapper);
    }

    /**
     * 替代已废弃的 {@link DefaultTyping#EVERYTHING}：以 {@link DefaultTyping#NON_FINAL}
     * 为基础，额外为项目内的 {@code final} DTO / Java {@code record}，以及 {@code java.time.*}、
     * {@code java.math.*} 与不可变集合保留类型信息，同时完整保留 {@link BasicPolymorphicTypeValidator} 白名单校验。
     */
    private static final class CacheTypeResolverBuilder extends DefaultTypeResolverBuilder {
        private static final long serialVersionUID = 1L;

        CacheTypeResolverBuilder(PolymorphicTypeValidator ptv) {
            super(ptv, DefaultTyping.NON_FINAL, JsonTypeInfo.As.WRAPPER_ARRAY);
        }

        private CacheTypeResolverBuilder(CacheTypeResolverBuilder base, Class<?> defaultImpl) {
            super(base, defaultImpl);
        }

        @Override
        public DefaultTypeResolverBuilder withDefaultImpl(Class<?> defaultImpl) {
            if (_defaultImpl == defaultImpl) {
                return this;
            }
            return new CacheTypeResolverBuilder(this, defaultImpl);
        }

        @Override
        public boolean useForType(JavaType t) {
            if (t.isPrimitive()) {
                return false;
            }
            if (super.useForType(t)) {
                return true;
            }
            JavaType target = t;
            while (target.isArrayType() || target.isReferenceType()) {
                target = target.isArrayType() ? target.getContentType() : target.getReferencedType();
            }
            Class<?> raw = target.getRawClass();
            if (TreeNode.class.isAssignableFrom(raw) || target.isEnumType()) {
                return false;
            }
            if (target.isFinal()) {
                String pkg = raw.getPackageName();
                return pkg.equals("com.eypasoft.euframe")
                        || pkg.startsWith("com.eypasoft.euframe.")
                        || pkg.startsWith("java.time")
                        || pkg.startsWith("java.math")
                        || Collection.class.isAssignableFrom(raw)
                        || Map.class.isAssignableFrom(raw);
            }
            return false;
        }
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
