package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.content.api.ManageContentSearchIndexUseCase;
import com.eypasoft.euframe.content.api.ManageContentSearchIndexUseCase.SynonymSnapshot;
import com.eypasoft.euframe.forum.api.ManageForumSearchIndexUseCase;
import com.eypasoft.euframe.meilisearch.MeilisearchClient;
import com.eypasoft.euframe.meilisearch.MeilisearchConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 全站搜索引擎客户端装配根与多实例单写入租约增量对账调度。
 *
 * <p>严格面向 {@link ManageContentSearchIndexUseCase} 与 {@link ManageForumSearchIndexUseCase} 入站端口编程，
 * 不直接耦合各业务模块内部的出站适配器实现。多实例部署下由 {@link ScheduledTaskRunner} 保证同一时刻仅单个实例消费脏队列，
 * 其余副本节点仅做轻量级远程索引就绪探测。</p>
 */
@Configuration
public class MeilisearchSearchConfiguration {

    @Bean
    public MeilisearchClient meilisearchClient(
            @Value("${app.search.meilisearch.enabled:false}") boolean enabled,
            @Value("${app.search.meilisearch.url:}") String url,
            @Value("${app.search.meilisearch.api-key:}") String apiKey,
            @Value("${app.search.meilisearch.index-prefix:euframe_}") String indexPrefix,
            @Value("${app.search.meilisearch.connect-timeout:1500ms}") Duration connectTimeout,
            @Value("${app.search.meilisearch.read-timeout:2500ms}") Duration readTimeout,
            @Value("${app.search.meilisearch.write-timeout:15s}") Duration writeTimeout,
            @Value("${app.search.meilisearch.circuit-cooldown:15s}") Duration circuitCooldown
    ) {
        return new MeilisearchClient(new MeilisearchConfig(
                enabled, url, apiKey, indexPrefix, connectTimeout, readTimeout, writeTimeout, circuitCooldown
        ));
    }

    @Component
    public static class SearchIndexSyncScheduler {
        private static final String SYNC_TASK_NAME = "search:meilisearch-index-sync";
        private static final Duration SYNC_LEASE = Duration.ofSeconds(30);

        private final MeilisearchClient client;
        private final ManageContentSearchIndexUseCase contentSearchIndex;
        private final ManageForumSearchIndexUseCase forumSearchIndex;
        private final ScheduledTaskRunner taskRunner;

        public SearchIndexSyncScheduler(
                MeilisearchClient client,
                ManageContentSearchIndexUseCase contentSearchIndex,
                ManageForumSearchIndexUseCase forumSearchIndex,
                ScheduledTaskRunner taskRunner
        ) {
            this.client = client;
            this.contentSearchIndex = contentSearchIndex;
            this.forumSearchIndex = forumSearchIndex;
            this.taskRunner = taskRunner;
        }

        @Scheduled(
                initialDelayString = "${app.search.meilisearch.sync-initial-delay-ms:3000}",
                fixedDelayString = "${app.search.meilisearch.sync-delay-ms:5000}"
        )
        public void syncIndexes() {
            if (!client.isConfigured()) return;
            boolean executedAsLeader = taskRunner.tryRun(SYNC_TASK_NAME, SYNC_LEASE, () -> {
                contentSearchIndex.pollIncrementalSync();
                SynonymSnapshot snapshot = contentSearchIndex.currentSynonyms();
                forumSearchIndex.pollIncrementalSync(snapshot.revisionSeq(), snapshot.synonyms());
            });
            if (!executedAsLeader) {
                contentSearchIndex.observeRemoteReadiness();
                forumSearchIndex.observeRemoteReadiness();
            }
        }
    }
}
