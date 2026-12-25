package com.eypasoft.euframe.content.api;

import com.eypasoft.euframe.content.api.query.ContentSearchEngineStatusView;

import java.util.List;
import java.util.Map;

/**
 * 管理端与后台调度的作品检索引擎状态查询、增量对账及全量重建入站端口。
 */
public interface ManageContentSearchIndexUseCase {

    /**
     * 当前生效的同义词词典快照（附带单调递增修订序号，供多业务索引按序号幂等跳过重复推送）。
     */
    record SynonymSnapshot(long revisionSeq, int groupCount, Map<String, List<String>> synonyms) {
        public SynonymSnapshot {
            synonyms = synonyms == null ? Map.of() : Map.copyOf(synonyms);
        }
    }

    /**
     * 读取当前检索引擎活跃模式、健康度、索引文档规模与同义词生效组数。
     */
    ContentSearchEngineStatusView status();

    /**
     * 立即执行一次同义词词典推送与作品索引对账。
     *
     * @param fullRebuild {@code true} 时在临时索引构建并原子切换以清除幽灵文档；{@code false} 时消费增量脏队列
     */
    ContentSearchEngineStatusView synchronize(boolean fullRebuild);

    /**
     * 定时任务触发的非阻塞增量对账入口；已有任务在途时立即跳过。
     */
    void pollIncrementalSync();

    /**
     * 多实例部署下未持有写入租约的副本节点探测远程索引就绪状态。
     */
    void observeRemoteReadiness();

    /**
     * 读取缓存的当前同义词词典快照，供论坛等其他业务索引共享同一套同义词表。
     */
    SynonymSnapshot currentSynonyms();
}
