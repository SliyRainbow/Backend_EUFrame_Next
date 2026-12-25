package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.content.api.ManageContentSearchIndexUseCase;
import com.eypasoft.euframe.content.application.port.out.ContentSearchIndexPort;
import com.eypasoft.euframe.content.api.query.ContentSearchEngineStatusView;
import org.springframework.stereotype.Service;

/**
 * 作品全文检索引擎状态查询、增量对账与全量重建应用服务。
 */
@Service
public class ContentSearchIndexAdministrationService implements ManageContentSearchIndexUseCase {
    private final ContentSearchIndexPort searchIndex;

    public ContentSearchIndexAdministrationService(ContentSearchIndexPort searchIndex) {
        this.searchIndex = searchIndex;
    }

    @Override
    public ContentSearchEngineStatusView status() {
        return searchIndex.status();
    }

    @Override
    public ContentSearchEngineStatusView synchronize(boolean fullRebuild) {
        return searchIndex.synchronize(fullRebuild);
    }

    @Override
    public void pollIncrementalSync() {
        searchIndex.pollIncrementalSync();
    }

    @Override
    public void observeRemoteReadiness() {
        searchIndex.observeRemoteReadiness();
    }

    @Override
    public SynonymSnapshot currentSynonyms() {
        return searchIndex.currentSynonyms();
    }
}
