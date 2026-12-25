package com.eypasoft.euframe.forum.application.port.out;

import java.util.List;
import java.util.Map;

/**
 * 论坛帖子外部全文检索索引同步出站端口。
 */
public interface ForumSearchIndexPort {

    void synchronize(boolean fullRebuild, long synonymRevision, Map<String, List<String>> synonyms);

    void pollIncrementalSync(long synonymRevision, Map<String, List<String>> synonyms);

    void observeRemoteReadiness();
}
