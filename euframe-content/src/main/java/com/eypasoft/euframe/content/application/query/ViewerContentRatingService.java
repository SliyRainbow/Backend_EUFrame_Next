package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.application.port.out.ViewerAccessPassPort;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.springframework.stereotype.Service;

/** Only ADULT content requires a premium pass; publication and visibility are checked separately. */
@Service
public class ViewerContentRatingService implements GetViewerContentRatingUseCase {

    private final ViewerAccessPassPort passes;

    public ViewerContentRatingService(ViewerAccessPassPort passes) {
        this.passes = passes;
    }

    @Override
    public ContentRating viewerRating(AuthenticatedAccount viewer) {
        if (viewer == null || viewer.getId() == null) {
            return ContentRating.MATURE;
        }
        // 审核职责需要看到全部内容；与 MediaAssetContentController 的版主判定同一组角色
        String role = viewer.getRole();
        if ("ADMIN".equals(role) || "EDITOR".equals(role)) return ContentRating.ADULT;

        return passes.activePassRating(viewer.getId()).filter(rating -> rating == ContentRating.ADULT)
                .orElse(ContentRating.MATURE);
    }
}
