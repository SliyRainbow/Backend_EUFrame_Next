package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.application.query.CreatorDashboardView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;

public interface GetCreatorDashboardUseCase {
    CreatorDashboardView.Dashboard dashboard(long ownerId);

    PageResult<CreatorDashboardView.Item> works(
            long ownerId,
            ArticleType type,
            ArticleStatus status,
            WorkSort sort,
            int page,
            int size
    );

    enum WorkSort { UPDATED, VIEWS, LIKES }
}
