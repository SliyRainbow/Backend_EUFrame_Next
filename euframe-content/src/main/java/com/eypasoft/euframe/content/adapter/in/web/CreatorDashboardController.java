package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.application.port.in.BatchManageCreatorWorksUseCase;
import com.eypasoft.euframe.content.application.port.in.GetCreatorDashboardUseCase;
import com.eypasoft.euframe.content.application.port.in.GetCreatorDashboardUseCase.WorkSort;
import com.eypasoft.euframe.content.application.query.CreatorDashboardView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/content/creator")
@Validated
public class CreatorDashboardController {
    private final GetCreatorDashboardUseCase creatorDashboard;
    private final BatchManageCreatorWorksUseCase batchWorks;

    @Autowired
    public CreatorDashboardController(
            GetCreatorDashboardUseCase creatorDashboard,
            BatchManageCreatorWorksUseCase batchWorks
    ) {
        this.creatorDashboard = creatorDashboard;
        this.batchWorks = batchWorks;
    }

    CreatorDashboardController(GetCreatorDashboardUseCase creatorDashboard) {
        this(creatorDashboard, null);
    }

    @GetMapping(value = "/dashboard", produces = "application/json")
    public ApiData<CreatorDashboardView.Dashboard> dashboard(
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(creatorDashboard.dashboard(AuthenticatedPrincipals.requireUserId(user, "请先登录")));
    }

    @GetMapping(value = "/works", produces = "application/json")
    public ApiData<PageResult<CreatorDashboardView.Item>> works(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(required = false) ArticleType type,
            @RequestParam(required = false) ArticleStatus status,
            @RequestParam(required = false) @Size(max = 100) String keyword,
            @RequestParam(defaultValue = "UPDATED") WorkSort sort,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        return new ApiData<>(creatorDashboard.works(
                AuthenticatedPrincipals.requireUserId(user, "请先登录"), type, status, keyword, sort, page, size));
    }

    @PostMapping(value = "/works/batch/delete", produces = "application/json")
    public ApiData<BatchManageCreatorWorksUseCase.BatchResult> batchDeleteWorks(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestBody @Valid BatchDeleteWorksRequest request
    ) {
        long actorId = AuthenticatedPrincipals.requireUserId(user, "请先登录");
        List<BatchManageCreatorWorksUseCase.WorkTarget> targets = request.items().stream()
                .map(item -> new BatchManageCreatorWorksUseCase.WorkTarget(item.id(), item.expectedVersion()))
                .toList();
        return new ApiData<>(batchWorks.batchDelete(actorId, targets));
    }

    @PostMapping(value = "/works/batch/status", produces = "application/json")
    public ApiData<BatchManageCreatorWorksUseCase.BatchResult> batchUpdateWorkStatus(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestBody @Valid BatchStatusWorksRequest request
    ) {
        long actorId = AuthenticatedPrincipals.requireUserId(user, "请先登录");
        List<BatchManageCreatorWorksUseCase.WorkTarget> targets = request.items().stream()
                .map(item -> new BatchManageCreatorWorksUseCase.WorkTarget(item.id(), item.expectedVersion()))
                .toList();
        return new ApiData<>(batchWorks.batchUpdateStatus(actorId, request.status(), targets));
    }

    public record BatchWorkItem(
            @NotNull @Positive Long id,
            @NotNull @PositiveOrZero Long expectedVersion
    ) { }

    public record BatchDeleteWorksRequest(
            @NotEmpty @Size(max = BatchManageCreatorWorksUseCase.MAX_BATCH_SIZE) List<@Valid BatchWorkItem> items
    ) { }

    public record BatchStatusWorksRequest(
            @NotNull ArticleStatus status,
            @NotEmpty @Size(max = BatchManageCreatorWorksUseCase.MAX_BATCH_SIZE) List<@Valid BatchWorkItem> items
    ) { }
}
