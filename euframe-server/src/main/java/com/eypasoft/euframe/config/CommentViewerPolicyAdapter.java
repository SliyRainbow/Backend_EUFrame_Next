package com.eypasoft.euframe.config;

import com.eypasoft.euframe.content.application.query.ContentAccessPolicy;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentViewerPolicy;
import org.springframework.stereotype.Component;

@Component
public class CommentViewerPolicyAdapter implements CommentViewerPolicy {
    private final ContentAccessPolicy access;

    public CommentViewerPolicyAdapter(ContentAccessPolicy access) { this.access = access; }

    @Override
    public Audience audience(Long viewerId) {
        return new Audience(access.reader(viewerId).rating().atMostNames(), access.enabledTypes());
    }
}
