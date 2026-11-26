package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.ContentRating;
import java.util.List;

public interface MediaAssetVisibilityPort {
    List<Reference> readableReferences(long assetId, ContentRating rating);

    default List<Reference> readableReferences(long assetId, ContentRating rating, Long viewerId) {
        return readableReferences(assetId, rating);
    }

    /** Playback/cover uses can be public while an attachment download in the body remains restricted. */
    record Reference(long articleId, long authorId, boolean inlinePublic, String bodyHtml) { }
}
