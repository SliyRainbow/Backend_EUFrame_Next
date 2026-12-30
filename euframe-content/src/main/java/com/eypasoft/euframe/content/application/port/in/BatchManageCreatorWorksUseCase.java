package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.api.model.ArticleStatus;

import java.util.List;

/** 创作者批量删除与批量状态变更用例（单次上限 50 项，单条失败不影响其余条目）。 */
public interface BatchManageCreatorWorksUseCase {
    int MAX_BATCH_SIZE = 50;

    BatchResult batchDelete(long actorId, List<WorkTarget> items);

    BatchResult batchUpdateStatus(long actorId, ArticleStatus targetStatus, List<WorkTarget> items);

    record WorkTarget(long id, long expectedVersion) { }

    record FailedItem(String id, int status, String reason) { }

    record BatchResult(List<String> succeeded, List<FailedItem> failed) {
        public BatchResult {
            succeeded = List.copyOf(succeeded);
            failed = List.copyOf(failed);
        }
    }
}
