package com.eypasoft.euframe.content.api;

import com.eypasoft.euframe.content.api.query.MediaAssetCatalogView;

import java.util.Set;

/** 论坛修订可用的公开图片。调用方先在论坛域校验帖子的修订权限。 */
public interface ForumImageCatalog {
    enum Scope { SELF, TOPIC }

    MediaAssetCatalogView.Page listTopicImages(
            long topicId, long operatorId, Scope scope, String keyword, String cursor, int size);

    /** 在帖子修订事务内校验并锁定本次新增的图片，直至站内引用登记完成。 */
    void requireNewImages(long operatorId, Set<Long> assetIds);
}
