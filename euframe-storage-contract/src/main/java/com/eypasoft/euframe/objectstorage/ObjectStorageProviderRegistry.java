package com.eypasoft.euframe.objectstorage;

import java.util.List;

/**
 * provider 注册表。装配层（euframe-server）负责注册所有可用实现，
 * 业务层通过它取得"当前激活"的 provider（可由后台配置动态切换）
 * 或按 providerId 解析历史会话/资产所绑定的 provider。
 */
public interface ObjectStorageProviderRegistry {

    /** 当前激活的上传 provider（新上传会话使用）。 */
    ObjectStorageProvider active();

    /**
     * 按 providerId 解析 provider。已有会话/资产必须继续使用其创建时
     * 绑定的 provider，即使激活配置已切换。
     *
     * @throws ObjectStorageException CONFIGURATION——providerId 未注册（如已下线的厂商）
     */
    ObjectStorageProvider require(String providerId);

    /** 所有已注册 provider（诊断与后台展示用）。 */
    List<ObjectStorageProvider> all();
}
