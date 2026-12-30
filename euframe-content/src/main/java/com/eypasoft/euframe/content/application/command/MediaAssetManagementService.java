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
import java.util.Set;

@Service
public class MediaAssetManagementService implements ManageMediaAssetsUseCase {
    private final MediaAssetManagementPort assets;
    private final TransactionTemplate perItemTransaction;

    @Autowired
    public MediaAssetManagementService(MediaAssetManagementPort assets, PlatformTransactionManager transactionManager) {
        this.assets = assets;
        if (transactionManager == null) {
            this.perItemTransaction = null;
        } else {
            TransactionTemplate template = new TransactionTemplate(transactionManager);
            template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            this.perItemTransaction = template;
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
        List<String> succeeded = new ArrayList<>();
        List<FailedAsset> failed = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (Long assetId : assetIds) {
            if (assetId == null || assetId <= 0) {
                failed.add(new FailedAsset(assetId == null ? "" : Long.toString(assetId), 400, "媒体资源 ID 无效"));
                continue;
            }
            if (!seen.add(assetId)) {
                failed.add(new FailedAsset(Long.toString(assetId), 400, "重复的媒体资源 ID"));
                continue;
            }
            try {
                if (perItemTransaction != null) {
                    perItemTransaction.executeWithoutResult(tx -> deleteInternal(ownerId, assetId));
                } else {
                    deleteInternal(ownerId, assetId);
                }
                succeeded.add(Long.toString(assetId));
            } catch (BusinessException exception) {
                failed.add(new FailedAsset(Long.toString(assetId), exception.getStatus(), exception.getMessage()));
            } catch (DataIntegrityViolationException exception) {
                failed.add(new FailedAsset(Long.toString(assetId), 409, "该文件仍被作品、修订稿或站内内容引用，无法删除"));
            }
        }
        return new BatchDeleteResult(succeeded, failed);
    }

    private void deleteInternal(long ownerId, long assetId) {
        var asset = owned(ownerId, assetId);
        if (asset.status() == MediaAssetStatus.DELETED) return;
        if (asset.status() == MediaAssetStatus.UPLOADING || asset.status() == MediaAssetStatus.PROCESSING) {
            throw new BusinessException(409, "文件仍在处理中，请稍后再试");
        }
        if (assets.isInUse(assetId)) {
            throw new BusinessException(409, "该文件仍被作品、修订稿或站内内容引用，无法删除");
        }
        assets.delete(assetId);
    }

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
