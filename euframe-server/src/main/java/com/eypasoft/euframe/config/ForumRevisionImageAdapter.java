package com.eypasoft.euframe.config;

import com.eypasoft.euframe.content.api.ForumImageCatalog;
import com.eypasoft.euframe.forum.application.port.out.ForumRevisionImagePort;
import org.springframework.stereotype.Component;

import java.util.Set;

/** 通过内容域的媒体目录契约校验论坛修订图片。 */
@Component
public class ForumRevisionImageAdapter implements ForumRevisionImagePort {
    private final ForumImageCatalog images;

    public ForumRevisionImageAdapter(ForumImageCatalog images) {
        this.images = images;
    }

    @Override
    public void requireNewImages(long operatorId, Set<Long> assetIds) {
        images.requireNewImages(operatorId, assetIds);
    }
}
