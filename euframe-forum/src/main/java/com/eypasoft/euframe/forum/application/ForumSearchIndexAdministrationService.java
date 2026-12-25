package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.forum.api.ManageForumSearchIndexUseCase;
import com.eypasoft.euframe.forum.application.port.out.ForumSearchIndexPort;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * 论坛全文检索索引对账与重建应用服务。
 */
@Service
public class ForumSearchIndexAdministrationService implements ManageForumSearchIndexUseCase {
    private final ForumSearchIndexPort searchIndex;

    public ForumSearchIndexAdministrationService(ForumSearchIndexPort searchIndex) {
        this.searchIndex = searchIndex;
    }

    @Override
    public void synchronize(boolean fullRebuild, long synonymRevision, Map<String, List<String>> synonyms) {
        searchIndex.synchronize(fullRebuild, synonymRevision, synonyms);
    }

    @Override
    public void pollIncrementalSync(long synonymRevision, Map<String, List<String>> synonyms) {
        searchIndex.pollIncrementalSync(synonymRevision, synonyms);
    }

    @Override
    public void observeRemoteReadiness() {
        searchIndex.observeRemoteReadiness();
    }
}
