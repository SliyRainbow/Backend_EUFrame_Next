package com.eypasoft.euframe.meilisearch;

import java.util.List;

/**
 * 面向 {@link MeilisearchIndexSynchronizer} 的领域数据源回调接口。
 *
 * <p>由各业务域的 Meilisearch 适配器实现，将关系型数据库的全量扫描、脏队列认领/加载/确认与清理逻辑
 * 与共享同步编排引擎解耦，确保 {@code euframe-search-meili} 模块不反向依赖任何业务域模块。</p>
 *
 * @param <D> 领域脏队列条目类型
 */
public interface MeilisearchIndexSyncSource<D> {

    /**
     * 全量分页扫描单批次载荷。
     *
     * @param documents  当前批次待写入的文档列表；为空时表示扫描结束
     * @param nextCursor 下一批次分页游标
     */
    record FullScanBatch(List<?> documents, long nextCursor) {
        public FullScanBatch {
            documents = documents == null ? List.of() : documents;
        }

        public static FullScanBatch empty(long cursor) {
            return new FullScanBatch(List.of(), cursor);
        }
    }

    /**
     * 脏队列单批次待同步文档变更载荷。
     *
     * @param upserts      待覆盖写入的公开文档列表
     * @param deleteDocIds 待从外部索引删除的文档主键列表
     */
    record DirtyDocumentBatch(List<?> upserts, List<String> deleteDocIds) {
        public DirtyDocumentBatch {
            upserts = upserts == null ? List.of() : upserts;
            deleteDocIds = deleteDocIds == null ? List.of() : deleteDocIds;
        }
    }

    /**
     * 读取当前脏队列的最高修订序号，用于在全量扫描前记录安全清理边界。
     */
    long currentMaxDirtyRevision();

    /**
     * 清理修订序号不超过 {@code maxRevisionSeq} 的历史脏记录，保留全量扫描期间并发产生的新记录。
     */
    void purgeDirtyUpTo(long maxRevisionSeq);

    /**
     * 按游标分页加载一批公开可检索文档。
     */
    FullScanBatch loadFullScanBatch(long cursor, int batchSize);

    /**
     * 按修订序号升序认领一批待同步脏记录（不提前删除，待外部索引任务成功后再确认）。
     */
    List<D> claimDirtyBatch(int batchSize);

    /**
     * 根据认领的脏记录加载待写入文档与待删除文档主键。
     */
    DirtyDocumentBatch loadDirtyDocuments(List<D> claimed);

    /**
     * 在 Meilisearch 写入与删除任务全部成功后确认并删除已处理的脏记录。
     */
    void acknowledgeDirtyBatch(List<D> claimed);

    /**
     * 当同义词词典成功同步至 Meilisearch 后回调（可选）。
     */
    default void onSynonymsSynced() {
    }

    /**
     * 当一轮全量重建、首次冷启动全量扫描或增量同步完成后回调（可选）。
     */
    default void onSyncCompleted() {
    }
}
