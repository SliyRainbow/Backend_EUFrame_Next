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
import java.util.function.Consumer;
import java.util.function.Function;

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
        return executeBatch(
                actorId,
                items,
                "无权删除他人的文章",
                "文章已在别处改过，请刷新后再删除",
                null,
                versionedTargets -> {
                    Set<Long> deletedIds = articles.batchSoftDelete(actorId, versionedTargets);
                    if (!deletedIds.isEmpty()) {
                        revisions.deleteBatch(deletedIds);
                    }
                    return deletedIds;
                }
        );
    }

    @Override
    @Transactional
    public BatchResult batchUpdateStatus(long actorId, ArticleStatus targetStatus, List<WorkTarget> items) {
        validateBatchInput(actorId, items);
        validateSupportedTarget(targetStatus);
        return executeBatch(
                actorId,
                items,
                "无权操作他人的文章",
                "文章已在别处改过，请刷新后再操作",
                current -> validateTransition(current.status(), targetStatus),
                versionedTargets -> articles.batchUpdateStatus(actorId, targetStatus, versionedTargets)
        );
    }

    private BatchResult executeBatch(
            long actorId,
            List<WorkTarget> items,
            String forbiddenMessage,
            String conflictMessage,
            Consumer<BatchArticleState> stateValidator,
            Function<List<VersionedArticle>, Set<Long>> batchExecutor
    ) {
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
                failures[item.index()] = new FailedItem(Long.toString(id), 403, forbiddenMessage);
                continue;
            }
            if (stateValidator != null) {
                try {
                    stateValidator.accept(current);
                } catch (BusinessException exception) {
                    failures[item.index()] = new FailedItem(Long.toString(id), exception.getStatus(), exception.getMessage());
                    continue;
                }
            }
            if (current.version() != item.target().expectedVersion()) {
                failures[item.index()] = new FailedItem(Long.toString(id), 409, conflictMessage);
                continue;
            }
            eligible.add(item);
            versionedTargets.add(new VersionedArticle(id, item.target().expectedVersion()));
        }

        if (!versionedTargets.isEmpty()) {
            Set<Long> appliedIds = batchExecutor.apply(versionedTargets);
            for (IndexedTarget item : eligible) {
                long id = item.target().id();
                if (appliedIds.contains(id)) {
                    succeededFlags[item.index()] = true;
                } else {
                    failures[item.index()] = new FailedItem(Long.toString(id), 409, conflictMessage);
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

    private static void validateSupportedTarget(ArticleStatus targetStatus) {
        if (targetStatus != ArticleStatus.ARCHIVED && targetStatus != ArticleStatus.DRAFT) {
            throw new BusinessException("批量状态变更仅支持归档（ARCHIVED）或转为草稿（DRAFT）");
        }
    }

    private static void validateTransition(ArticleStatus current, ArticleStatus target) {
        if (current == target) {
            throw new BusinessException(409, "文章已处于目标状态");
        }
        if (target == ArticleStatus.ARCHIVED) {
            if (current == ArticleStatus.IN_REVIEW) {
                throw new BusinessException(409, "审核中的文章不能直接归档，请先撤回草稿");
            }
            return;
        }
        if (target == ArticleStatus.DRAFT && current == ArticleStatus.PUBLISHED) {
            throw new BusinessException(409, "已发布文章不能直接转为草稿，请先归档或提交修订");
        }
    }

    private record IndexedTarget(int index, WorkTarget target) { }
}
