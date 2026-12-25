package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 一次投稿写入引用到的媒体资产（按 id 一次批量读出）与写入者。
 *
 * <p>「存在、属于写入者、已就绪、类型正确」四条校验只写在这里，报错带上字段名。</p>
 */
final class ReferencedAssets {

    private final Map<Long, MediaAsset> assets;
    private final Set<Long> allowedOwnerIds;
    private final Set<Long> retainedAssetIds;

    ReferencedAssets(Map<Long, MediaAsset> assets, long actorId) {
        this(assets, Set.of(actorId), Set.of());
    }

    ReferencedAssets(Map<Long, MediaAsset> assets, long actorId, Set<Long> retainedAssetIds) {
        this(assets, Set.of(actorId), retainedAssetIds);
    }

    ReferencedAssets(Map<Long, MediaAsset> assets, Set<Long> allowedOwnerIds, Set<Long> retainedAssetIds) {
        this.assets = Map.copyOf(assets);
        this.allowedOwnerIds = Set.copyOf(allowedOwnerIds);
        this.retainedAssetIds = Set.copyOf(retainedAssetIds);
    }

    /** 收集待批量读取的资产 id；空值与非正数跳过，由后面的校验给出可读的报错。 */
    static void collect(Set<Long> ids, Long id) {
        if (id != null && id > 0) ids.add(id);
    }

    MediaAsset require(long id, MediaKind kind, String field) {
        return require(id, EnumSet.of(kind), field);
    }

    /** 可接受的类型不止一种时用，如游戏资源文件：新上传的是 ARCHIVE，老站迁入的记作 OTHER。 */
    MediaAsset require(long id, Set<MediaKind> accepted, String field) {
        if (id <= 0) throw new BusinessException(field + " ID 无效");
        MediaAsset asset = assets.get(id);
        if (asset == null) throw new BusinessException(field + "不存在");
        if (!allowedOwnerIds.contains(asset.ownerId()) && !retainedAssetIds.contains(id)) {
            throw new BusinessException(403, field + "不属于当前用户或当前作品");
        }
        if (asset.status() != MediaAssetStatus.READY) throw new BusinessException(field + "尚未处理完成");
        if (!accepted.contains(asset.kind())) {
            throw new BusinessException(field + "类型不正确，需要 "
                    + accepted.stream().map(Enum::name).collect(Collectors.joining("/")));
        }
        return asset;
    }

    void optional(Long id, MediaKind kind, String field) {
        if (id != null) require(id, kind, field);
    }
}
