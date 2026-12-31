package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.application.port.in.ManageMediaAssetsUseCase;
import com.eypasoft.euframe.content.application.port.out.MediaAssetManagementPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class MediaAssetManagementService implements ManageMediaAssetsUseCase {
    private static final String IN_USE_REASON = "该文件仍被作品、修订稿或站内内容引用，无法删除";
    private static final String PROCESSING_REASON = "文件仍在处理中，请稍后再试";

    private final MediaAssetManagementPort assets;
    private final TransactionTemplate batchTransaction;
    private final TransactionTemplate perItemTransaction;

    @Autowired
    public MediaAssetManagementService(MediaAssetManagementPort assets, PlatformTransactionManager transactionManager) {
        this.assets = assets;
        if (transactionManager == null) {
            this.batchTransaction = null;
            this.perItemTransaction = null;
        } else {
            TransactionTemplate batchTemplate = new TransactionTemplate(transactionManager);
            batchTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            this.batchTransaction = batchTemplate;
            TransactionTemplate perItemTemplate = new TransactionTemplate(transactionManager);
            perItemTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            this.perItemTransaction = perItemTemplate;
        }
    }

    public MediaAssetManagementService(MediaAssetManagementPort assets) {
        this(assets, null);
    }

    @Override
    @Transactional
    public void rename(long ownerId, long assetId, String filename) {
        var asset = owned(ownerId, assetId);
        if (asset.status() == MediaAssetStatus.DELETED) throw missing();
        String name = filename == null ? "" : filename.strip();
        if (name.isEmpty() || name.length() > 255 || name.equals(".") || name.equals("..")
                || name.chars().anyMatch(c -> Character.isISOControl(c) || c == '/' || c == '\\')) {
            throw new BusinessException("文件名须为 1–255 个字符，且不能包含路径或控制字符");
        }
        String extension = extension(asset.filename());
        if (!extension.isEmpty() && !extension.equalsIgnoreCase(extension(name))) {
            throw new BusinessException("重命名时请保留原文件扩展名");
        }
        assets.rename(assetId, name);
    }

    @Override
    @Transactional
    public void delete(long ownerId, long assetId) {
        deleteInternal(ownerId, assetId);
    }

    @Override
    public BatchDeleteResult batchDelete(long ownerId, List<Long> assetIds) {
        if (ownerId <= 0) throw new BusinessException(401, "请先登录");
        if (assetIds == null || assetIds.isEmpty()) throw new BusinessException("请选择至少一个媒体文件");
        if (assetIds.size() > MAX_BATCH_SIZE) {
            throw new BusinessException("单次最多批量删除 " + MAX_BATCH_SIZE + " 个媒体文件");
        }
        FailedAsset[] failures = new FailedAsset[assetIds.size()];
        boolean[] succeededFlags = new boolean[assetIds.size()];
        List<IndexedAsset> validItems = new ArrayList<>(assetIds.size());
        Set<Long> seen = new HashSet<>();
        for (int i = 0; i < assetIds.size(); i++) {
            Long assetId = assetIds.get(i);
            if (assetId == null || assetId <= 0) {
                failures[i] = new FailedAsset(assetId == null ? "" : Long.toString(assetId), 400, "媒体资源 ID 无效");
                continue;
            }
            if (!seen.add(assetId)) {
                failures[i] = new FailedAsset(Long.toString(assetId), 400, "重复的媒体资源 ID");
                continue;
            }
            validItems.add(new IndexedAsset(i, assetId));
        }
        if (validItems.isEmpty()) {
            return buildBatchResult(assetIds, succeededFlags, failures);
        }

        try {
            if (batchTransaction != null) {
                batchTransaction.executeWithoutResult(tx -> deleteBatchInternal(ownerId, validItems, succeededFlags, failures));
            } else {
                deleteBatchInternal(ownerId, validItems, succeededFlags, failures);
            }
        } catch (DataIntegrityViolationException exception) {
            for (IndexedAsset item : validItems) {
                succeededFlags[item.index()] = false;
                failures[item.index()] = null;
            }
            fallbackDeletePerItem(ownerId, validItems, succeededFlags, failures);
        }
        return buildBatchResult(assetIds, succeededFlags, failures);
    }

    private void deleteBatchInternal(
            long ownerId,
            List<IndexedAsset> validItems,
            boolean[] succeededFlags,
            FailedAsset[] failures
    ) {
        List<Long> validIds = validItems.stream().map(IndexedAsset::assetId).toList();
        Map<Long, MediaAssetManagementPort.OwnedAsset> locked = assets.lockOwnedBatch(ownerId, validIds);
        List<IndexedAsset> candidates = new ArrayList<>(validItems.size());

        for (IndexedAsset item : validItems) {
            MediaAssetManagementPort.OwnedAsset asset = locked.get(item.assetId());
            if (asset == null) {
                failures[item.index()] = new FailedAsset(Long.toString(item.assetId()), 404, "文件不存在或无权管理");
            } else if (asset.status() == MediaAssetStatus.DELETED) {
                succeededFlags[item.index()] = true;
            } else if (asset.status() == MediaAssetStatus.UPLOADING || asset.status() == MediaAssetStatus.PROCESSING) {
                failures[item.index()] = new FailedAsset(Long.toString(item.assetId()), 409, PROCESSING_REASON);
            } else {
                candidates.add(item);
            }
        }

        if (candidates.isEmpty()) {
            return;
        }

        List<Long> candidateIds = candidates.stream().map(IndexedAsset::assetId).toList();
        Set<Long> inUse = assets.findInUseBatch(candidateIds);
        List<IndexedAsset> toDelete = new ArrayList<>(candidates.size());
        for (IndexedAsset item : candidates) {
            if (inUse.contains(item.assetId())) {
                failures[item.index()] = new FailedAsset(Long.toString(item.assetId()), 409, IN_USE_REASON);
            } else {
                toDelete.add(item);
            }
        }

        if (!toDelete.isEmpty()) {
            assets.deleteBatch(toDelete.stream().map(IndexedAsset::assetId).toList());
            for (IndexedAsset item : toDelete) {
                succeededFlags[item.index()] = true;
            }
        }
    }

    private void fallbackDeletePerItem(
            long ownerId,
            List<IndexedAsset> validItems,
            boolean[] succeededFlags,
            FailedAsset[] failures
    ) {
        for (IndexedAsset item : validItems) {
            try {
                if (perItemTransaction != null) {
                    perItemTransaction.executeWithoutResult(tx -> deleteInternal(ownerId, item.assetId()));
                } else {
                    deleteInternal(ownerId, item.assetId());
                }
                succeededFlags[item.index()] = true;
            } catch (BusinessException exception) {
                failures[item.index()] = new FailedAsset(Long.toString(item.assetId()), exception.getStatus(), exception.getMessage());
            } catch (DataIntegrityViolationException exception) {
                failures[item.index()] = new FailedAsset(Long.toString(item.assetId()), 409, IN_USE_REASON);
            }
        }
    }

    private static BatchDeleteResult buildBatchResult(
            List<Long> assetIds,
            boolean[] succeededFlags,
            FailedAsset[] failures
    ) {
        List<String> succeeded = new ArrayList<>();
        List<FailedAsset> failed = new ArrayList<>();
        for (int i = 0; i < assetIds.size(); i++) {
            if (succeededFlags[i]) {
                succeeded.add(Long.toString(assetIds.get(i)));
            } else if (failures[i] != null) {
                failed.add(failures[i]);
            }
        }
        return new BatchDeleteResult(succeeded, failed);
    }

    private void deleteInternal(long ownerId, long assetId) {
        var asset = owned(ownerId, assetId);
        if (asset.status() == MediaAssetStatus.DELETED) return;
        if (asset.status() == MediaAssetStatus.UPLOADING || asset.status() == MediaAssetStatus.PROCESSING) {
            throw new BusinessException(409, PROCESSING_REASON);
        }
        if (assets.isInUse(assetId)) {
            throw new BusinessException(409, IN_USE_REASON);
        }
        assets.delete(assetId);
    }

    private record IndexedAsset(int index, long assetId) { }

    private MediaAssetManagementPort.OwnedAsset owned(long ownerId, long assetId) {
        if (ownerId <= 0) throw new BusinessException(401, "请先登录");
        return assets.lockOwned(ownerId, assetId).orElseThrow(MediaAssetManagementService::missing);
    }

    private static BusinessException missing() { return new BusinessException(404, "文件不存在或无权管理"); }

    private static String extension(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        return dot <= 0 ? "" : name.substring(dot);
    }
}
