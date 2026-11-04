package com.eypasoft.euframe;

import com.eypasoft.euframe.config.RevisionCacheResolver;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.testsupport.RedisIntegrationServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import org.springframework.context.annotation.Configuration;

class CacheRevocationFailureIntegrationTest {
    @Test
    void aBrokenRedisConnectionCannotKeepServingARevokedValue() {
        try (var context = new AnnotationConfigApplicationContext(RedisCacheTestConfiguration.class)) {
            var jdbc = context.getBean(JdbcTemplate.class);
            jdbc.update("INSERT INTO system.configuration(config_key,config_name,config_value) VALUES('redis-revocation','visible','{}')");
            try {
                var probe = context.getBean(Probe.class);
                assertThat(probe.read()).isEqualTo("visible");
                // Real client lifecycle failure, after an actual Redis population.
                context.getBean(LettuceConnectionFactory.class).destroy();
                jdbc.update("UPDATE system.configuration SET config_name='revoked' WHERE config_key='redis-revocation'");
                assertThat(probe.read()).isEqualTo("revoked");
            } finally { jdbc.update("DELETE FROM system.configuration WHERE config_key='redis-revocation'"); }
        }
    }

    public static class Probe {
        private final JdbcTemplate jdbc;
        Probe(JdbcTemplate jdbc) { this.jdbc = jdbc; }
        @Cacheable(cacheNames = "system-config", key = "'redis-revocation'", cacheResolver = "revisionCacheResolver")
        public String read() { return jdbc.queryForObject("SELECT config_name FROM system.configuration WHERE config_key='redis-revocation'", String.class); }
    }

    @Configuration(proxyBeanMethods = false)
    @Import(EuframeApplication.CachingConfig.class)
    static class RedisCacheTestConfiguration {
        @Bean JdbcTemplate jdbc() { return new JdbcTemplate(PostgresIntegrationDatabase.dataSource()); }
        @Bean LettuceConnectionFactory connection() {
            return new LettuceConnectionFactory(new RedisStandaloneConfiguration(RedisIntegrationServer.host(), RedisIntegrationServer.port()));
        }
        @Bean CacheManager cacheManager(LettuceConnectionFactory connection) { return RedisCacheManager.create(connection); }
        @Bean RevisionCacheResolver revisionCacheResolver(ObjectProvider<CacheManager> manager) {
            return new RevisionCacheResolver(manager, new NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource()));
        }
        @Bean Probe probe(JdbcTemplate jdbc) { return new Probe(jdbc); }
    }
}
