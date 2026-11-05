package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.in.ManageMediaAssetsUseCase;
import com.eypasoft.euframe.content.application.port.out.MediaAssetManagementPort;
import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MediaAssetManagementService implements ManageMediaAssetsUseCase {
    private final MediaAssetManagementPort assets;

    public MediaAssetManagementService(MediaAssetManagementPort assets) {
        this.assets = assets;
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
