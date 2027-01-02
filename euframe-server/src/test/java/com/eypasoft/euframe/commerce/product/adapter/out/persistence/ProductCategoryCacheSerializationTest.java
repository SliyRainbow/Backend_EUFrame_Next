package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import com.eypasoft.euframe.config.RedisCacheConfig;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.RedisSerializer;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 验证包级私有的 {@link ProductCategoryCache.Catalog} 在生产 {@link RedisCacheConfig}
 * 的 {@code GenericJacksonJsonRedisSerializer} 下可无损往返序列化。
 */
class ProductCategoryCacheSerializationTest {

    private final RedisCacheConfig config = new RedisCacheConfig();

    @SuppressWarnings("unchecked")
    private final RedisSerializer<Object> values = (RedisSerializer<Object>) config
            .redisTemplate(mock(RedisConnectionFactory.class)).getValueSerializer();

    @Test
    void productCategoryCatalogSurvivesTheRoundTrip() {
        var empty = new ProductCategoryCache.Catalog(List.of());
        var populated = new ProductCategoryCache.Catalog(List.of(
                new ProductCategoryCache.Entry(1L, null, "acrylic", "亚克力", "立牌与挂件", 0, true),
                new ProductCategoryCache.Entry(5_000_000_002L, 1L, "standee", "立牌", null, 1, true)
        ));

        assertThat(roundTrip(empty)).isEqualTo(empty);
        assertThat(roundTrip(populated)).isEqualTo(populated);
    }

    private Object roundTrip(Object value) {
        return values.deserialize(values.serialize(value));
    }
}
