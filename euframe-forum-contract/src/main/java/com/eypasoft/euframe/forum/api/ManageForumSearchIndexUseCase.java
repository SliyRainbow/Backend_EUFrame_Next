package com.eypasoft.euframe.forum.api;

import java.util.List;
import java.util.Map;

/**
 * 论坛帖子全文检索索引对账、全量重建与共享同义词词典同步入站端口。
 */
public interface ManageForumSearchIndexUseCase {

    /**
     * 立即执行论坛索引的增量对账或全量蓝绿重建。
     */
    void synchronize(boolean fullRebuild, long synonymRevision, Map<String, List<String>> synonyms);

    /**
     * 定时任务触发的非阻塞增量对账；已有同步任务在途时立即跳过。
     */
    void pollIncrementalSync(long synonymRevision, Map<String, List<String>> synonyms);

    /**
     * 多实例部署下未持有写入租约的副本节点探测远程论坛索引就绪状态。
     */
    void observeRemoteReadiness();
}
