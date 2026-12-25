package com.eypasoft.euframe.content.api.query;

import java.time.Instant;

/**
 * 作品全文检索引擎运行状态与同义词词典同步快照（管理后台观测视图）。
 *
 * @param activeEngine          当前实际承载在线查询的引擎标识（{@code MEILISEARCH} 或 {@code POSTGRES_FALLBACK}）
 * @param meilisearchConfigured 部署环境是否已启用并配置 Meilisearch 服务地址
 * @param meilisearchHealthy    Meilisearch 节点健康检查与熔断器是否处于可用状态
 * @param indexReady            初始全量或增量索引及同义词词典是否已完成就绪引导
 * @param indexedDocuments      外部索引中当前存储的作品文档（含长篇分块）总数
 * @param activeSynonymGroups   当前从规范标签及同义词表构建生效的同义词等价组数量
 * @param lastSyncedAt          最近一次成功完成索引与同义词对账的时间戳
 */
public record ContentSearchEngineStatusView(
        String activeEngine,
        boolean meilisearchConfigured,
        boolean meilisearchHealthy,
        boolean indexReady,
        long indexedDocuments,
        int activeSynonymGroups,
        Instant lastSyncedAt
) {
}
