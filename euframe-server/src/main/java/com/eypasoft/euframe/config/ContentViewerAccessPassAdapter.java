package com.eypasoft.euframe.config;

import com.eypasoft.euframe.content.application.port.out.ViewerAccessPassPort;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.user.api.ContentAccessPassQuery;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Composition-root bridge from the content module's viewer-pass port to the
 * identity module's pass query. Ratings travel as strings across the module
 * boundary; unparseable values collapse to empty so the gate fails closed.
 */
@Component
public class ContentViewerAccessPassAdapter implements ViewerAccessPassPort {

    private final ContentAccessPassQuery passes;

    public ContentViewerAccessPassAdapter(ContentAccessPassQuery passes) {
        this.passes = passes;
    }

    @Override
    public Optional<ContentRating> activePassRating(long userId) {
        return passes.activeMaxRating(userId).flatMap(ContentRating::parse);
    }
}
