package com.eypasoft.euframe.user.service;

import java.util.Map;

/**
 * 内容统计提供者接口
 * 用于解耦 User 模块和 Content 模块
 */
public interface ContentStatProvider {
    /**
     * 获取指定用户的各项内容统计数据
     * @param userId 用户ID
     * @return Map<Key, Count>
     * Keys: "ALL_RESOURCES", "POST", "PRODUCT", "LIKES", etc.
     */
    Map<String, Long> getUserContentStats(Long userId);
}