package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.api.ManageContentSearchIndexUseCase.SynonymSnapshot;
import com.eypasoft.euframe.content.api.query.ContentSearchEngineStatusView;

import java.util.Collection;

/**
 * 作品全文检索外部索引管理、增量脏队列消费与同义词变更通知出站端口。
 */
public interface ContentSearchIndexPort {

    ContentSearchEngineStatusView status();

    ContentSearchEngineStatusView synchronize(boolean fullRebuild);

    void pollIncrementalSync();

    void observeRemoteReadiness();

    SynonymSnapshot currentSynonyms();

    /**
     * 当标签治理发生同义词合并、新增或解绑且事务已提交后，触发索引适配器立即消费同义词与脏队列变更。
     */
    void onTagSynonymsMutated(Collection<Long> affectedCanonicalTagIds);
}
