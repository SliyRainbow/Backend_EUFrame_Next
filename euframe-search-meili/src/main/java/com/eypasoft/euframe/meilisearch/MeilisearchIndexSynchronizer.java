package com.eypasoft.euframe.meilisearch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * 组合式 Meilisearch 索引同步编排器。
 *
 * <p>集中封装同步互斥锁、全量重建 CAS 防重入、索引设置与同义词按需下发、首次冷启动全量扫描、
 * 蓝绿临时索引原子切换与失败清理、脏队列增量排空及远程就绪探测，消除各业务检索适配器之间的状态机重复。</p>
 *
 * @param <D> 领域脏队列条目类型
 */
public class MeilisearchIndexSynchronizer<D> {
    private static final Logger log = LoggerFactory.getLogger(MeilisearchIndexSynchronizer.class);
    private static final int DEFAULT_BATCH_SIZE = 200;
    private static final Duration DEFAULT_LOCK_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration ENSURE_INDEX_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration UPDATE_SETTINGS_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration UPDATE_SYNONYMS_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration SWAP_INDEXES_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration DELETE_STAGING_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration DELTA_TASK_TIMEOUT = Duration.ofSeconds(15);

    /**
     * 单次同步使用的同义词快照载荷。
     *
     * @param revisionSeq 同义词修订序号
     * @param synonyms    同义词映射表
     * @param forceUpdate 是否强制下发同义词更新（例如领域层标记了本地脏标志）
     */
    public record SynonymPayload(
            long revisionSeq,
            Map<String, List<String>> synonyms,
            boolean forceUpdate
    ) {
        public SynonymPayload {
            synonyms = synonyms == null ? Map.of() : synonyms;
        }

        public static SynonymPayload of(long revisionSeq, Map<String, List<String>> synonyms) {
            return new SynonymPayload(revisionSeq, synonyms, false);
        }
    }

    /**
     * 同步并发冲突异常工厂，由业务适配器注入各自精确的领域冲突异常（如 409 BusinessException）。
     *
     * @param rebuildInProgress 全量重建 CAS 竞争失败时抛出的异常工厂
     * @param lockTimeout       等待同步锁超时时抛出的异常工厂
     * @param lockInterrupted   等待同步锁被中断时抛出的异常工厂
     */
    public record ConflictExceptions(
            Supplier<? extends RuntimeException> rebuildInProgress,
            Supplier<? extends RuntimeException> lockTimeout,
            Supplier<? extends RuntimeException> lockInterrupted
    ) {
        public ConflictExceptions {
            Objects.requireNonNull(rebuildInProgress, "rebuildInProgress must not be null");
            Objects.requireNonNull(lockTimeout, "lockTimeout must not be null");
            Objects.requireNonNull(lockInterrupted, "lockInterrupted must not be null");
        }
    }

    /**
     * 单个 Meilisearch 索引的同步配置参数。
     *
     * @param indexSuffix         逻辑索引后缀（配合 {@link MeilisearchConfig#indexName(String)} 拼接前缀）
     * @param primaryKey          文档主键字段名（例如 {@code "docId"} 或 {@code "id"}）
     * @param indexSettings       索引可检索/可过滤/可排序与排序规则配置
     * @param syncBatchSize       全量分页与脏队列单批条数
     * @param fullScanTaskTimeout 全量扫描单批写入任务的最大等待时长
     * @param lockTimeout         显式同步请求等待互斥锁的最大时长
     * @param conflictExceptions  并发冲突异常工厂
     */
    public record Config(
            String indexSuffix,
            String primaryKey,
            MeiliIndexSettings indexSettings,
            int syncBatchSize,
            Duration fullScanTaskTimeout,
            Duration lockTimeout,
            ConflictExceptions conflictExceptions
    ) {
        public Config {
            if (indexSuffix == null || indexSuffix.isBlank()) {
                throw new IllegalArgumentException("indexSuffix must not be blank");
            }
            if (primaryKey == null || primaryKey.isBlank()) {
                throw new IllegalArgumentException("primaryKey must not be blank");
            }
            Objects.requireNonNull(indexSettings, "indexSettings must not be null");
            syncBatchSize = syncBatchSize <= 0 ? DEFAULT_BATCH_SIZE : syncBatchSize;
            Objects.requireNonNull(fullScanTaskTimeout, "fullScanTaskTimeout must not be null");
            lockTimeout = lockTimeout == null || lockTimeout.isNegative() || lockTimeout.isZero()
                    ? DEFAULT_LOCK_TIMEOUT : lockTimeout;
            Objects.requireNonNull(conflictExceptions, "conflictExceptions must not be null");
        }
    }

    private final MeilisearchClient meilisearch;
    private final Config config;
    private final MeilisearchIndexSyncSource<D> source;

    private final ReentrantLock syncLock = new ReentrantLock();
    private final AtomicBoolean fullRebuildInProgress = new AtomicBoolean(false);
    private final AtomicBoolean settingsApplied = new AtomicBoolean(false);
    private final AtomicBoolean indexReady = new AtomicBoolean(false);
    private final AtomicLong lastSynonymsRevision = new AtomicLong(-1L);
    private final AtomicInteger lastSynonymsSignature = new AtomicInteger(0);

    public MeilisearchIndexSynchronizer(
            MeilisearchClient meilisearch,
            Config config,
            MeilisearchIndexSyncSource<D> source
    ) {
        this.meilisearch = meilisearch;
        this.config = Objects.requireNonNull(config, "config must not be null");
        this.source = Objects.requireNonNull(source, "source must not be null");
    }

    public boolean isConfigured() {
        return meilisearch != null && meilisearch.isConfigured();
    }

    public boolean isIndexReady() {
        return indexReady.get();
    }

    public boolean isAvailableForQuery() {
        return meilisearch != null && meilisearch.isAvailableForQuery() && indexReady.get();
    }

    public String liveIndexUid() {
        return meilisearch.config().indexName(config.indexSuffix());
    }

    /**
     * 执行显式同步或蓝绿无损全量重建。
     *
     * <p>全量重建通过 CAS 拒绝并发重入；增量同步与全量重建均受带超时的互斥锁保护。</p>
     */
    public void synchronize(boolean fullRebuild, Supplier<SynonymPayload> synonymSupplier) {
        if (!isConfigured()) return;
        if (fullRebuild) {
            if (!fullRebuildInProgress.compareAndSet(false, true)) {
                throw config.conflictExceptions().rebuildInProgress().get();
            }
            try {
                acquireSyncLockWithTimeout();
                try {
                    runSynchronizationLocked(true, synonymSupplier);
                } finally {
                    syncLock.unlock();
                }
            } finally {
                fullRebuildInProgress.set(false);
            }
            return;
        }
        acquireSyncLockWithTimeout();
        try {
            runSynchronizationLocked(false, synonymSupplier);
        } finally {
            syncLock.unlock();
        }
    }

    /**
     * 后台定时增量同步入口：非阻塞尝试获取同步锁，若已有同步或重建在执行则立即跳过。
     */
    public void pollIncrementalSync(Supplier<SynonymPayload> synonymSupplier) {
        if (!isConfigured()) return;
        if (!syncLock.tryLock()) return;
        try {
            runSynchronizationLocked(false, synonymSupplier);
        } catch (Exception exception) {
            log.warn("Background Meilisearch incremental sync skipped for [{}] due to error: {}",
                    config.indexSuffix(), exception.getMessage());
        } finally {
            syncLock.unlock();
        }
    }

    /**
     * 后台自愈场景仅排空脏队列（不重复刷新设置或同义词）：仅在索引已就绪且非阻塞取锁成功时执行。
     */
    public void drainDirtyQueueIfReady() {
        if (!isConfigured() || !indexReady.get()) return;
        if (!syncLock.tryLock()) return;
        try {
            drainDirtyQueue(liveIndexUid());
        } catch (Exception exception) {
            log.warn("Background Meilisearch self-healing skipped for [{}] due to error: {}",
                    config.indexSuffix(), exception.getMessage());
        } finally {
            syncLock.unlock();
        }
    }

    /**
     * 只读探测远程索引是否已初始化并包含文档，用于多实例启动后快速切换到 Meilisearch 查询路径。
     */
    public void observeRemoteReadiness() {
        if (indexReady.get() || !isConfigured()) return;
        try {
            if (meilisearch.checkHealth() && meilisearch.fetchDocumentCount(liveIndexUid()) > 0L) {
                indexReady.set(true);
            }
        } catch (MeilisearchException ignored) {
            // 远程尚未初始化完成时维持本地数据库降级
        }
    }

    private void acquireSyncLockWithTimeout() {
        try {
            if (!syncLock.tryLock(config.lockTimeout().toMillis(), TimeUnit.MILLISECONDS)) {
                throw config.conflictExceptions().lockTimeout().get();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw config.conflictExceptions().lockInterrupted().get();
        }
    }

    private void runSynchronizationLocked(boolean fullRebuild, Supplier<SynonymPayload> synonymSupplier) {
        SynonymPayload rawPayload = synonymSupplier == null ? null : synonymSupplier.get();
        SynonymPayload synonymPayload = rawPayload == null ? SynonymPayload.of(-1L, Map.of()) : rawPayload;
        String liveUid = liveIndexUid();

        if (fullRebuild) {
            rebuildViaAtomicIndexSwap(liveUid, synonymPayload);
            return;
        }

        if (!settingsApplied.get()) {
            requireTaskSucceeded(meilisearch.ensureIndex(liveUid, config.primaryKey()), ENSURE_INDEX_TIMEOUT, "ensureIndex");
            requireTaskSucceeded(meilisearch.updateSettings(liveUid, config.indexSettings()), UPDATE_SETTINGS_TIMEOUT, "updateSettings");
            settingsApplied.set(true);
        }

        Map<String, List<String>> synonyms = synonymPayload.synonyms();
        int signature = synonyms.hashCode();
        if (synonymPayload.forceUpdate()
                || synonymPayload.revisionSeq() != lastSynonymsRevision.get()
                || signature != lastSynonymsSignature.get()) {
            requireTaskSucceeded(meilisearch.updateSynonyms(liveUid, synonyms), UPDATE_SYNONYMS_TIMEOUT, "updateSynonyms");
            lastSynonymsRevision.set(synonymPayload.revisionSeq());
            lastSynonymsSignature.set(signature);
            source.onSynonymsSynced();
        }

        boolean needsInitialBootstrap = !indexReady.get() && meilisearch.fetchDocumentCount(liveUid) == 0L;
        if (needsInitialBootstrap) {
            long maxDirtyBeforeBootstrap = source.currentMaxDirtyRevision();
            populateIndexFromFullScan(liveUid);
            source.purgeDirtyUpTo(maxDirtyBeforeBootstrap);
            indexReady.set(true);
            source.onSyncCompleted();
            return;
        }

        drainDirtyQueue(liveUid);
        indexReady.set(true);
        source.onSyncCompleted();
    }

    private void rebuildViaAtomicIndexSwap(String liveUid, SynonymPayload synonymPayload) {
        long maxDirtyBeforeScan = source.currentMaxDirtyRevision();
        String stagingUid = liveUid + "_rebuild_" + System.currentTimeMillis();
        Map<String, List<String>> synonyms = synonymPayload.synonyms();
        try {
            requireTaskSucceeded(meilisearch.ensureIndex(liveUid, config.primaryKey()), ENSURE_INDEX_TIMEOUT, "ensureLiveIndex");
            requireTaskSucceeded(meilisearch.ensureIndex(stagingUid, config.primaryKey()), ENSURE_INDEX_TIMEOUT, "createStagingIndex");
            requireTaskSucceeded(meilisearch.updateSettings(stagingUid, config.indexSettings()), UPDATE_SETTINGS_TIMEOUT, "stagingSettings");
            requireTaskSucceeded(meilisearch.updateSynonyms(stagingUid, synonyms), UPDATE_SYNONYMS_TIMEOUT, "stagingSynonyms");
            populateIndexFromFullScan(stagingUid);
            requireTaskSucceeded(meilisearch.swapIndexes(liveUid, stagingUid), SWAP_INDEXES_TIMEOUT, "swapIndexes");
        } finally {
            long deleteTask = meilisearch.deleteIndex(stagingUid);
            if (deleteTask >= 0) {
                meilisearch.waitForTask(deleteTask, DELETE_STAGING_TIMEOUT);
            }
        }
        source.purgeDirtyUpTo(maxDirtyBeforeScan);
        // 若重建期间有新的并发写写入了脏队列，紧接着消费追平
        drainDirtyQueue(liveUid);
        settingsApplied.set(true);
        lastSynonymsRevision.set(synonymPayload.revisionSeq());
        lastSynonymsSignature.set(synonyms.hashCode());
        source.onSynonymsSynced();
        indexReady.set(true);
        source.onSyncCompleted();
    }

    private void populateIndexFromFullScan(String targetIndexUid) {
        long cursor = 0L;
        List<Long> tasks = new ArrayList<>();
        while (true) {
            MeilisearchIndexSyncSource.FullScanBatch batch = source.loadFullScanBatch(cursor, config.syncBatchSize());
            if (batch == null || batch.documents().isEmpty()) break;
            tasks.add(meilisearch.upsertDocuments(targetIndexUid, config.primaryKey(), batch.documents()));
            cursor = batch.nextCursor();
        }
        for (long taskUid : tasks) {
            requireTaskSucceeded(taskUid, config.fullScanTaskTimeout(), "fullScanUpsert");
        }
    }

    private void drainDirtyQueue(String liveUid) {
        while (true) {
            List<D> claimed = source.claimDirtyBatch(config.syncBatchSize());
            if (claimed == null || claimed.isEmpty()) break;
            MeilisearchIndexSyncSource.DirtyDocumentBatch batch = source.loadDirtyDocuments(claimed);
            long upsertTask = -1L;
            long deleteTask = -1L;
            if (batch != null && !batch.upserts().isEmpty()) {
                upsertTask = meilisearch.upsertDocuments(liveUid, config.primaryKey(), batch.upserts());
            }
            if (batch != null && !batch.deleteDocIds().isEmpty()) {
                deleteTask = meilisearch.deleteDocuments(liveUid, batch.deleteDocIds());
            }
            requireTaskSucceeded(upsertTask, DELTA_TASK_TIMEOUT, "deltaUpsert");
            requireTaskSucceeded(deleteTask, DELTA_TASK_TIMEOUT, "deltaDelete");
            source.acknowledgeDirtyBatch(claimed);
        }
    }

    private void requireTaskSucceeded(long taskUid, Duration maxWait, String operation) {
        if (taskUid < 0) return;
        if (!meilisearch.waitForTask(taskUid, maxWait)) {
            throw new MeilisearchException("Meilisearch task " + taskUid + " did not succeed during " + operation, 500);
        }
    }
}
