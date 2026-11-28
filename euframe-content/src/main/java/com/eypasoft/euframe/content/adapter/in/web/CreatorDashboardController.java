package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.port.in.GetCreatorDashboardUseCase;
import com.eypasoft.euframe.content.application.port.in.GetCreatorDashboardUseCase.WorkSort;
import com.eypasoft.euframe.content.application.query.CreatorDashboardView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/content/creator")
@Validated
public class CreatorDashboardController {
    private final GetCreatorDashboardUseCase creatorDashboard;

    public CreatorDashboardController(GetCreatorDashboardUseCase creatorDashboard) {
        this.creatorDashboard = creatorDashboard;
    }

    @GetMapping(value = "/dashboard", produces = "application/json")
    public ApiData<CreatorDashboardView.Dashboard> dashboard(
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(creatorDashboard.dashboard(ownerId(user)));
    }

    @GetMapping(value = "/works", produces = "application/json")
    public ApiData<PageResult<CreatorDashboardView.Item>> works(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(required = false) ArticleType type,
            @RequestParam(required = false) ArticleStatus status,
            @RequestParam(defaultValue = "UPDATED") WorkSort sort,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        return new ApiData<>(creatorDashboard.works(ownerId(user), type, status, sort, page, size));
    }

    private static long ownerId(AuthenticatedUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "请先登录");
        }
        return user.getId();
    }
}
