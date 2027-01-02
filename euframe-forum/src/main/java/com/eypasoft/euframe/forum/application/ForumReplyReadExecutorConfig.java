package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.concurrent.BoundedReadExecutors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;

/**
 * 论坛回复列表与楼中楼展开只读扇出的专用有界线程池。
 *
 * <p>并发度保守控制在数据库连接池上限（默认 20）以下，避免回复只读扇出把 HikariCP 打满或借用
 * {@link java.util.concurrent.ForkJoinPool#commonPool()} 执行阻塞 JDBC 查询；
 * 队列满时由调用线程兜底执行以施加背压。</p>
 */
@Configuration(proxyBeanMethods = false)
public class ForumReplyReadExecutorConfig {
    public static final String BEAN_NAME = "forumReplyReadExecutor";
    static final int DEFAULT_POOL_SIZE = 6;
    static final int DEFAULT_QUEUE_CAPACITY = 16;

    @Bean(name = BEAN_NAME, destroyMethod = "shutdownGracefully")
    public ExecutorService forumReplyReadExecutor(
            @Value("${app.forum.reply.read-pool.size:" + DEFAULT_POOL_SIZE + "}") int poolSize,
            @Value("${app.forum.reply.read-pool.queue-capacity:" + DEFAULT_QUEUE_CAPACITY + "}") int queueCapacity) {
        return BoundedReadExecutors.create("forum-reply-read-", poolSize, queueCapacity);
    }
}
