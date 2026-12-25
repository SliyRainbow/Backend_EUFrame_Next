package com.eypasoft.euframe.forum.application.port.out;

import java.util.Set;

/** 校验并保留本次后台修订新增的站内图片，避免保存期间资产被删除。 */
public interface ForumRevisionImagePort {
    void requireNewImages(long operatorId, Set<Long> assetIds);
}
