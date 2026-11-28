package com.eypasoft.euframe.recommendation.history.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.recommendation.history.application.port.in.ManageViewHistoryUseCase;
import com.eypasoft.euframe.recommendation.history.application.query.ViewHistoryView;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 自己的浏览历史。只有「我的」，路径里没有用户 id：别人的历史没有任何读法。
 * 整组路由在 SecurityConfig 里要求登录。
 */
@RestController
@RequestMapping("/api/v1/me/history")
@Validated
public class ViewHistoryController {
    private final ManageViewHistoryUseCase history;
    private final GetViewerContentRatingUseCase viewerRatings;

    public ViewHistoryController(ManageViewHistoryUseCase history, GetViewerContentRatingUseCase viewerRatings) {
        this.history = history;
        this.viewerRatings = viewerRatings;
    }

    /** 详情页停留满几秒后上报。PUT：同一部作品重复上报只刷新时间，天然幂等。 */
    @PutMapping(value = "/{articleId}", produces = "application/json")
    public ApiData<RecordResponse> record(@PathVariable @Positive long articleId,
                                         @AuthenticationPrincipal AuthenticatedAccount viewer) {
        return new ApiData<>(new RecordResponse(
                history.record(userIdOf(viewer), articleId, viewerRatings.viewerRating(viewer))));
    }

    @GetMapping(produces = "application/json")
    public ApiData<ViewHistoryView.Page> page(
            @RequestParam(required = false) @Size(max = 128) String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size,
            @AuthenticationPrincipal AuthenticatedAccount viewer
    ) {
        return new ApiData<>(history.page(userIdOf(viewer), cursor, size, viewerRatings.viewerRating(viewer)));
    }

    @DeleteMapping("/{articleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable @Positive long articleId,
                               @AuthenticationPrincipal AuthenticatedAccount viewer) {
        history.remove(userIdOf(viewer), articleId);
    }

    @DeleteMapping(produces = "application/json")
    public ApiData<ClearResponse> clear(@AuthenticationPrincipal AuthenticatedAccount viewer) {
        return new ApiData<>(new ClearResponse(history.clear(userIdOf(viewer))));
    }

    /** @param recorded 关掉了历史记录、或作品看不到时为 false */
    public record RecordResponse(boolean recorded) { }

    public record ClearResponse(int removed) { }

    private static long userIdOf(AuthenticatedAccount viewer) {
        // 路由本身要求登录；这里再挡一次，匹配规则哪天被改松也不会拿空主体去读写历史
        if (viewer == null || viewer.getId() == null) throw new BusinessException(401, "请先登录");
        return viewer.getId();
    }
}
