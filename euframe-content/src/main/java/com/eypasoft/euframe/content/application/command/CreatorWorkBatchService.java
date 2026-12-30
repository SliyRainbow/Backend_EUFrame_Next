package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.application.port.in.BatchManageCreatorWorksUseCase;
import com.eypasoft.euframe.content.application.port.in.DeleteContentArticleUseCase;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 创作者作品批量操作协调服务：不开启外层大事务，逐条调用独立事务服务以实现单条失败隔离与缓存精确失效。
 */
@Service
public class CreatorWorkBatchService implements BatchManageCreatorWorksUseCase {

    private final DeleteContentArticleUseCase deleteArticle;
    private final TransitionContentArticleStatusService statusTransition;

    public CreatorWorkBatchService(
            DeleteContentArticleUseCase deleteArticle,
            TransitionContentArticleStatusService statusTransition
    ) {
        this.deleteArticle = deleteArticle;
        this.statusTransition = statusTransition;
    }

    @Override
    public BatchResult batchDelete(long actorId, List<WorkTarget> items) {
        validateBatchInput(actorId, items);
        List<String> succeeded = new ArrayList<>();
        List<FailedItem> failed = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (WorkTarget item : items) {
            if (item == null || item.id() <= 0) {
                failed.add(new FailedItem(item == null ? "" : Long.toString(item.id()), 400, "文章 ID 无效"));
                continue;
            }
            if (!seen.add(item.id())) {
                failed.add(new FailedItem(Long.toString(item.id()), 400, "重复的文章 ID"));
                continue;
            }
            if (item.expectedVersion() < 0) {
                failed.add(new FailedItem(Long.toString(item.id()), 400, "expectedVersion 不能为负数"));
                continue;
            }
            try {
                deleteArticle.delete(item.id(), actorId, item.expectedVersion());
                succeeded.add(Long.toString(item.id()));
            } catch (BusinessException exception) {
                failed.add(new FailedItem(Long.toString(item.id()), exception.getStatus(), exception.getMessage()));
            }
        }
        return new BatchResult(succeeded, failed);
    }

    @Override
    public BatchResult batchUpdateStatus(long actorId, ArticleStatus targetStatus, List<WorkTarget> items) {
        validateBatchInput(actorId, items);
        TransitionContentArticleStatusService.validateSupportedTarget(targetStatus);
        List<String> succeeded = new ArrayList<>();
        List<FailedItem> failed = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (WorkTarget item : items) {
            if (item == null || item.id() <= 0) {
                failed.add(new FailedItem(item == null ? "" : Long.toString(item.id()), 400, "文章 ID 无效"));
                continue;
            }
            if (!seen.add(item.id())) {
                failed.add(new FailedItem(Long.toString(item.id()), 400, "重复的文章 ID"));
                continue;
            }
            if (item.expectedVersion() < 0) {
                failed.add(new FailedItem(Long.toString(item.id()), 400, "expectedVersion 不能为负数"));
                continue;
            }
            try {
                statusTransition.transitionStatus(item.id(), actorId, item.expectedVersion(), targetStatus);
                succeeded.add(Long.toString(item.id()));
            } catch (BusinessException exception) {
                failed.add(new FailedItem(Long.toString(item.id()), exception.getStatus(), exception.getMessage()));
            }
        }
        return new BatchResult(succeeded, failed);
    }

    private static void validateBatchInput(long actorId, List<WorkTarget> items) {
        if (actorId <= 0) throw new BusinessException(401, "请先登录");
        if (items == null || items.isEmpty()) throw new BusinessException("请选择至少一部作品");
        if (items.size() > MAX_BATCH_SIZE) {
            throw new BusinessException("单次最多批量操作 " + MAX_BATCH_SIZE + " 部作品");
        }
    }
}
