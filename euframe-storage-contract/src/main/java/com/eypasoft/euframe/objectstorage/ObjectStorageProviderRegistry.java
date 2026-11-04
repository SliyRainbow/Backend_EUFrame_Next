package com.eypasoft.euframe.objectstorage;

import java.util.List;

/**
 * 按存储位置取 provider。装配层（euframe-server）负责实现：每个位置由它的适配器创建一个 provider，
 * 业务层通过它取得默认上传位置的 provider（后台可切换），或按位置代码解析历史会话/资产所在的 provider。
 */
public interface ObjectStorageProviderRegistry {

    /** 默认上传位置的 provider（新上传会话使用）。 */
    ObjectStorageProvider active();

    /**
     * 按位置代码解析 provider。已有会话/资产必须继续使用其创建时所在的位置，即使默认上传位置已切换。
     *
     * @throws ObjectStorageException CONFIGURATION——位置不存在，或它的适配器没有安装
     */
    ObjectStorageProvider require(String locationCode);

    /** 所有已启用位置的 provider（诊断与后台展示用）。 */
    List<ObjectStorageProvider> all();

    /** Enumerate recovery targets without initializing providers. Includes disabled locations. */
    List<String> recoveryLocationCodes();
}
