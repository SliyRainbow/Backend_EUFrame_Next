package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.common.concurrent.BoundedReadExecutors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;

/**
 * 推荐只读查询扇出的专用有界线程池。
 *
 * <p>并发度保守控制在数据库连接池上限（默认 20）以下，避免推荐请求把 HikariCP 打满或借用
 * {@link java.util.concurrent.ForkJoinPool#commonPool()} 执行阻塞 JDBC 查询；队列满时由调用线程兜底执行以施加背压。</p>
 */
@Configuration(proxyBeanMethods = false)
public class RecommendationReadExecutorConfig {
    public static final String BEAN_NAME = "recommendationReadExecutor";
    static final int DEFAULT_POOL_SIZE = 6;
    static final int DEFAULT_QUEUE_CAPACITY = 16;

    @Bean(name = BEAN_NAME, destroyMethod = "shutdownGracefully")
    public ExecutorService recommendationReadExecutor(
            @Value("${app.recommendation.read-pool.size:" + DEFAULT_POOL_SIZE + "}") int poolSize,
            @Value("${app.recommendation.read-pool.queue-capacity:" + DEFAULT_QUEUE_CAPACITY + "}") int queueCapacity) {
        return BoundedReadExecutors.create("recommendation-read-", poolSize, queueCapacity);
    }
}
