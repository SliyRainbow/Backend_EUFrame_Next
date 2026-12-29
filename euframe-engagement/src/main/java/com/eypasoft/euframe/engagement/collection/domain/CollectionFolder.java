package com.eypasoft.euframe.engagement.collection.domain;

import java.time.Instant;

/** 用户收藏夹视图模型。 */
public record CollectionFolder(
        long id,
        String name,
        String description,
        CollectionVisibility visibility,
        boolean isDefault,
        long itemCount,
        Instant createdAt,
        Instant updatedAt
) { }
