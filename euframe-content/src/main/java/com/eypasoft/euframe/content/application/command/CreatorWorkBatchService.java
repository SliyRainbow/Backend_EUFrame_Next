package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.application.port.in.BatchManageCreatorWorksUseCase;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.port.out.UpdateContentArticlePort;
import com.eypasoft.euframe.content.application.port.out.UpdateContentArticlePort.BatchArticleState;
import com.eypasoft.euframe.content.application.port.out.UpdateContentArticlePort.VersionedArticle;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 创作者作品批量操作服务：在单次事务中通过集合化 JDBC 查询与更新完成批量删除和状态变更，
 * 保留按请求顺序的单条失败分类，并依赖表级触发器原子递增一次缓存版本。
 */
@Service
public class CreatorWorkBatchService implements BatchManageCreatorWorksUseCase {

    private final UpdateContentArticlePort articles;
    private final ArticleRevisionPort revisions;

    public CreatorWorkBatchService(UpdateContentArticlePort articles, ArticleRevisionPort revisions) {
        this.articles = articles;
        this.revisions = revisions;
    }

    @Override
    @Transactional
    public BatchResult batchDelete(long actorId, List<WorkTarget> items) {
        validateBatchInput(actorId, items);
        FailedItem[] failures = new FailedItem[items.size()];
        boolean[] succeededFlags = new boolean[items.size()];
        List<IndexedTarget> validItems = validateItems(items, failures);
        if (validItems.isEmpty()) {
            return buildResult(items, succeededFlags, failures);
        }

        List<Long> validIds = validItems.stream().map(item -> item.target().id()).toList();
        Map<Long, BatchArticleState> states = articles.findBatchStates(validIds);
        List<IndexedTarget> eligible = new ArrayList<>(validItems.size());
        List<VersionedArticle> versionedTargets = new ArrayList<>(validItems.size());

        for (IndexedTarget item : validItems) {
            long id = item.target().id();
            BatchArticleState current = states.get(id);
            if (current == null) {
                failures[item.index()] = new FailedItem(Long.toString(id), 404, "文章不存在");
            } else if (current.authorId() != actorId) {
                failures[item.index()] = new FailedItem(Long.toString(id), 403, "无权删除他人的文章");
            } else if (current.version() != item.target().expectedVersion()) {
                failures[item.index()] = new FailedItem(Long.toString(id), 409, "文章已在别处改过，请刷新后再删除");
            } else {
                eligible.add(item);
                versionedTargets.add(new VersionedArticle(id, item.target().expectedVersion()));
            }
        }

        if (!versionedTargets.isEmpty()) {
            Set<Long> deletedIds = articles.batchSoftDelete(actorId, versionedTargets);
            if (!deletedIds.isEmpty()) {
                revisions.deleteBatch(deletedIds);
            }
            for (IndexedTarget item : eligible) {
                long id = item.target().id();
                if (deletedIds.contains(id)) {
                    succeededFlags[item.index()] = true;
                } else {
                    failures[item.index()] = new FailedItem(Long.toString(id), 409, "文章已在别处改过，请刷新后再删除");
                }
            }
        }
        return buildResult(items, succeededFlags, failures);
    }

    @Override
    @Transactional
    public BatchResult batchUpdateStatus(long actorId, ArticleStatus targetStatus, List<WorkTarget> items) {
        validateBatchInput(actorId, items);
        TransitionContentArticleStatusService.validateSupportedTarget(targetStatus);
        FailedItem[] failures = new FailedItem[items.size()];
        boolean[] succeededFlags = new boolean[items.size()];
        List<IndexedTarget> validItems = validateItems(items, failures);
        if (validItems.isEmpty()) {
            return buildResult(items, succeededFlags, failures);
        }

        List<Long> validIds = validItems.stream().map(item -> item.target().id()).toList();
        Map<Long, BatchArticleState> states = articles.findBatchStates(validIds);
        List<IndexedTarget> eligible = new ArrayList<>(validItems.size());
        List<VersionedArticle> versionedTargets = new ArrayList<>(validItems.size());

        for (IndexedTarget item : validItems) {
            long id = item.target().id();
            BatchArticleState current = states.get(id);
            if (current == null) {
                failures[item.index()] = new FailedItem(Long.toString(id), 404, "文章不存在");
                continue;
            }
            if (current.authorId() != actorId) {
                failures[item.index()] = new FailedItem(Long.toString(id), 403, "无权操作他人的文章");
                continue;
            }
            try {
                TransitionContentArticleStatusService.validateTransition(current.status(), targetStatus);
            } catch (BusinessException exception) {
                failures[item.index()] = new FailedItem(Long.toString(id), exception.getStatus(), exception.getMessage());
                continue;
            }
            if (current.version() != item.target().expectedVersion()) {
                failures[item.index()] = new FailedItem(Long.toString(id), 409, "文章已在别处改过，请刷新后再操作");
                continue;
            }
            eligible.add(item);
            versionedTargets.add(new VersionedArticle(id, item.target().expectedVersion()));
        }

        if (!versionedTargets.isEmpty()) {
            Set<Long> updatedIds = articles.batchUpdateStatus(actorId, targetStatus, versionedTargets);
            for (IndexedTarget item : eligible) {
                long id = item.target().id();
                if (updatedIds.contains(id)) {
                    succeededFlags[item.index()] = true;
                } else {
                    failures[item.index()] = new FailedItem(Long.toString(id), 409, "文章已在别处改过，请刷新后再操作");
                }
            }
        }
        return buildResult(items, succeededFlags, failures);
    }

    private static List<IndexedTarget> validateItems(List<WorkTarget> items, FailedItem[] failures) {
        List<IndexedTarget> validItems = new ArrayList<>(items.size());
        Set<Long> seen = new HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            WorkTarget item = items.get(i);
            if (item == null || item.id() <= 0) {
                failures[i] = new FailedItem(item == null ? "" : Long.toString(item.id()), 400, "文章 ID 无效");
                continue;
            }
            if (!seen.add(item.id())) {
                failures[i] = new FailedItem(Long.toString(item.id()), 400, "重复的文章 ID");
                continue;
            }
            if (item.expectedVersion() < 0) {
                failures[i] = new FailedItem(Long.toString(item.id()), 400, "expectedVersion 不能为负数");
                continue;
            }
            validItems.add(new IndexedTarget(i, item));
        }
        return validItems;
    }

    private static BatchResult buildResult(List<WorkTarget> items, boolean[] succeededFlags, FailedItem[] failures) {
        List<String> succeeded = new ArrayList<>();
        List<FailedItem> failed = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            if (succeededFlags[i]) {
                succeeded.add(Long.toString(items.get(i).id()));
            } else if (failures[i] != null) {
                failed.add(failures[i]);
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

    private record IndexedTarget(int index, WorkTarget target) { }
}
