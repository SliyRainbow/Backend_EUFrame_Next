package com.eypasoft.euframe;

import com.eypasoft.euframe.config.RedisCacheConfig;
import com.eypasoft.euframe.testsupport.MiddlewareImages;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.dto.GrowthRuleDTO;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.JpaGrowthRuleAdapter;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.LevelRule;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.LevelRuleRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.SignInConfig;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.SignInConfigRepository;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.TaskRule;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.TaskRuleRepository;
import com.eypasoft.euframe.user.growth.application.port.out.GrowthRulePersistencePort;
import com.eypasoft.euframe.user.growth.domain.LevelThreshold;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证成长规则通过 {@code growth-rules} 写入 Redis 缓存，
 * 包括在活跃事务中命中缓存不回源数据库、缺失任务码不缓存空值、管理员变更提交后立即失效，
 * 以及 Redis 不可用时平滑回源。
 */
class GrowthRuleCacheIntegrationTest {

    @Test
    void repeatedGrowthRuleLookupsHitRedisEvenInsideActiveTransactions() {
        try (var context = new AnnotationConfigApplicationContext(CacheTestConfiguration.class)) {
            var levelRepo = context.getBean(LevelRuleRepository.class);
            var taskRepo = context.getBean(TaskRuleRepository.class);
            var signInRepo = context.getBean(SignInConfigRepository.class);
            var rules = context.getBean(GrowthRulePersistencePort.class);
            var tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));

            LevelRule lv1 = levelRule(1L, 1, 0, "LV1");
            LevelRule lv2 = levelRule(2L, 2, 100, "LV2");
            TaskRule dailyComment = taskRule(10L, "DAILY_COMMENT", "每日评论", 10, 5, 3, "DAILY", true);
            SignInConfig day1 = signInConfig(20L, 1, 5, 5, false);

            when(levelRepo.findAllByOrderByLevelAsc()).thenReturn(List.of(lv1, lv2));
            when(levelRepo.findAllByOrderByMinExpDesc()).thenReturn(List.of(lv2, lv1));
            when(taskRepo.findAll()).thenReturn(List.of(dailyComment));
            when(taskRepo.findByTaskCode("DAILY_COMMENT")).thenReturn(dailyComment);
            when(taskRepo.findByTaskCode("UNKNOWN_TASK")).thenReturn(null);
            when(signInRepo.findAllByOrderByDayNumberAsc()).thenReturn(List.of(day1));

            // 首次调用写入 Redis（含活跃事务场景，模拟 performSignIn / executeTask 持有行锁期间读取规则）
            tx.executeWithoutResult(status -> {
                assertThat(rules.levels()).hasSize(2);
                assertThat(rules.levelThresholds()).containsExactly(
                        new LevelThreshold(2, 100L),
                        new LevelThreshold(1, 0L)
                );
                assertThat(rules.tasks()).hasSize(1);
                assertThat(rules.task("DAILY_COMMENT")).isPresent();
                assertThat(rules.task("UNKNOWN_TASK")).isEmpty();
                assertThat(rules.signInConfigs()).hasSize(1);
            });

            // 后续无论是否在事务内重复读取，均命中 Redis 缓存
            for (int i = 0; i < 5; i++) {
                tx.executeWithoutResult(status -> {
                    assertThat(rules.levels()).hasSize(2);
                    assertThat(rules.levelThresholds()).hasSize(2);
                    assertThat(rules.tasks()).hasSize(1);
                    assertThat(rules.task("DAILY_COMMENT")).isPresent();
                    assertThat(rules.signInConfigs()).hasSize(1);
                });
            }

            verify(levelRepo, times(1)).findAllByOrderByLevelAsc();
            verify(levelRepo, times(1)).findAllByOrderByMinExpDesc();
            verify(taskRepo, times(1)).findAll();
            verify(taskRepo, times(1)).findByTaskCode("DAILY_COMMENT");
            verify(signInRepo, times(1)).findAllByOrderByDayNumberAsc();

            // 缺失任务码不缓存空值，再次查询仍可回源
            assertThat(rules.task("UNKNOWN_TASK")).isEmpty();
            verify(taskRepo, times(2)).findByTaskCode("UNKNOWN_TASK");

            var redis = new StringRedisTemplate(context.getBean(LettuceConnectionFactory.class));
            for (String suffix : List.of("levels", "level-thresholds", "tasks", "task:DAILY_COMMENT", "sign-in-configs")) {
                String cacheKey = "euframe:cache:v2:growth-rules:" + suffix;
                assertThat(redis.hasKey(cacheKey)).as("Expected Redis key %s", cacheKey).isTrue();
                Long ttlSeconds = redis.getExpire(cacheKey, TimeUnit.SECONDS);
                assertThat(ttlSeconds)
                        .isNotNull()
                        .isBetween(Duration.ofMinutes(4).toSeconds(), Duration.ofMinutes(10).toSeconds());
            }
            assertThat(redis.hasKey("euframe:cache:v2:growth-rules:task:UNKNOWN_TASK")).isFalse();
        }
    }

    @Test
    void adminRuleMutationsEvictCacheAfterCommitAndPreserveCacheOnRollback() {
        try (var context = new AnnotationConfigApplicationContext(CacheTestConfiguration.class)) {
            var levelRepo = context.getBean(LevelRuleRepository.class);
            var taskRepo = context.getBean(TaskRuleRepository.class);
            var signInRepo = context.getBean(SignInConfigRepository.class);
            var rules = context.getBean(GrowthRulePersistencePort.class);
            var tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));

            LevelRule v1 = levelRule(1L, 1, 0, "OldName");
            LevelRule v2 = levelRule(1L, 1, 0, "NewName");
            TaskRule taskV1 = taskRule(10L, "DAILY_POST", "旧投稿", 10, 5, 1, "DAILY", true);
            TaskRule taskV2 = taskRule(10L, "DAILY_POST", "新投稿", 20, 10, 2, "DAILY", true);
            SignInConfig signInV1 = signInConfig(20L, 1, 5, 5, false);
            SignInConfig signInV2 = signInConfig(20L, 1, 15, 10, true);

            when(levelRepo.findAllByOrderByLevelAsc()).thenReturn(List.of(v1), List.of(v2));
            when(taskRepo.findByTaskCode("DAILY_POST")).thenReturn(taskV1, taskV2);
            when(signInRepo.findAllByOrderByDayNumberAsc()).thenReturn(List.of(signInV1), List.of(signInV2));
            when(signInRepo.findAllForUpdate()).thenReturn(List.of(signInV1));

            // 预热缓存
            assertThat(rules.levels().getFirst().name()).isEqualTo("OldName");
            assertThat(rules.task("DAILY_POST").orElseThrow().name()).isEqualTo("旧投稿");
            assertThat(rules.signInConfigs().getFirst().rewardPoints()).isEqualTo(5);

            // 事务回滚不应提前失效缓存
            tx.executeWithoutResult(status -> {
                rules.saveLevel(new GrowthRuleDTO.Level(1L, 1, 0, "RolledBack", null, null));
                status.setRollbackOnly();
            });
            assertThat(rules.levels().getFirst().name()).isEqualTo("OldName");
            verify(levelRepo, times(1)).findAllByOrderByLevelAsc();

            // saveLevel 提交后立即清空 growth-rules 缓存
            tx.executeWithoutResult(status -> rules.saveLevel(new GrowthRuleDTO.Level(1L, 1, 0, "NewName", null, null)));
            assertThat(rules.levels().getFirst().name()).isEqualTo("NewName");
            assertThat(rules.task("DAILY_POST").orElseThrow().name()).isEqualTo("新投稿");
            assertThat(rules.signInConfigs().getFirst().rewardPoints()).isEqualTo(15);

            verify(levelRepo, times(2)).findAllByOrderByLevelAsc();
            verify(taskRepo, times(2)).findByTaskCode("DAILY_POST");
            verify(signInRepo, times(2)).findAllByOrderByDayNumberAsc();

            // 其余 4 个管理员写入口同样触发全量失效
            var redis = new StringRedisTemplate(context.getBean(LettuceConnectionFactory.class));
            String levelsKey = "euframe:cache:v2:growth-rules:levels";
            assertThat(redis.hasKey(levelsKey)).isTrue();

            tx.executeWithoutResult(status -> rules.deleteLevel(1L));
            assertThat(redis.hasKey(levelsKey)).isFalse();

            rules.levels();
            assertThat(redis.hasKey(levelsKey)).isTrue();
            tx.executeWithoutResult(status -> rules.saveTask(
                    new GrowthRuleDTO.Task(10L, "DAILY_POST", "新投稿", null, 20, 10, 2, "DAILY", true)));
            assertThat(redis.hasKey(levelsKey)).isFalse();

            rules.levels();
            assertThat(redis.hasKey(levelsKey)).isTrue();
            tx.executeWithoutResult(status -> rules.deleteTask(10L));
            assertThat(redis.hasKey(levelsKey)).isFalse();

            rules.levels();
            assertThat(redis.hasKey(levelsKey)).isTrue();
            tx.executeWithoutResult(status -> rules.replaceSignInConfigs(
                    List.of(new GrowthRuleDTO.SignIn(20L, 1, 15, 10, null, true))));
            assertThat(redis.hasKey(levelsKey)).isFalse();
        }
    }

    @Test
    void growthRuleLookupsFallBackToRepositoryWhenRedisIsUnavailable() {
        try (var context = new AnnotationConfigApplicationContext(CacheTestConfiguration.class)) {
            var levelRepo = context.getBean(LevelRuleRepository.class);
            var rules = context.getBean(GrowthRulePersistencePort.class);
            var redisContainer = context.getBean(GenericContainer.class);
            when(levelRepo.findAllByOrderByLevelAsc()).thenReturn(List.of(levelRule(1L, 1, 0, "Fallback")));

            redisContainer.stop();

            assertThat(rules.levels()).singleElement().extracting(GrowthRuleDTO.Level::name).isEqualTo("Fallback");
            verify(levelRepo, times(1)).findAllByOrderByLevelAsc();
        }
    }

    private static LevelRule levelRule(Long id, int level, int minExp, String name) {
        LevelRule entity = new LevelRule();
        entity.setId(id);
        entity.setLevel(level);
        entity.setMinExp(minExp);
        entity.setName(name);
        return entity;
    }

    private static TaskRule taskRule(Long id, String code, String name, int exp, int points,
                                     int dailyLimit, String type, boolean active) {
        TaskRule entity = new TaskRule();
        entity.setId(id);
        entity.setTaskCode(code);
        entity.setName(name);
        entity.setExpReward(exp);
        entity.setPointsReward(points);
        entity.setDailyLimit(dailyLimit);
        entity.setType(type);
        entity.setIsActive(active);
        return entity;
    }

    private static SignInConfig signInConfig(Long id, int dayNumber, int points, int exp, boolean cycleEnd) {
        SignInConfig entity = new SignInConfig();
        entity.setId(id);
        entity.setDayNumber(dayNumber);
        entity.setRewardPoints(points);
        entity.setRewardExp(exp);
        entity.setIsCycleEnd(cycleEnd);
        return entity;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @Import({EuframeApplication.CachingConfig.class, RedisCacheConfig.class})
    static class CacheTestConfiguration {
        @Bean(destroyMethod = "stop")
        GenericContainer<?> redisServer() {
            var container = new GenericContainer<>(MiddlewareImages.REDIS).withExposedPorts(6379);
            container.start();
            return container;
        }

        @Bean
        LettuceConnectionFactory redisConnectionFactory(GenericContainer<?> redisServer) {
            return new LettuceConnectionFactory(redisServer.getHost(), redisServer.getMappedPort(6379));
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return new DataSourceTransactionManager(PostgresIntegrationDatabase.dataSource());
        }

        @Bean
        LevelRuleRepository levelRuleRepository() {
            return mock(LevelRuleRepository.class);
        }

        @Bean
        TaskRuleRepository taskRuleRepository() {
            return mock(TaskRuleRepository.class);
        }

        @Bean
        SignInConfigRepository signInConfigRepository() {
            return mock(SignInConfigRepository.class);
        }

        @Bean
        GrowthRulePersistencePort growthRuleAdapter(
                LevelRuleRepository levels,
                TaskRuleRepository tasks,
                SignInConfigRepository signInConfigs
        ) {
            return new JpaGrowthRuleAdapter(levels, tasks, signInConfigs);
        }
    }
}
