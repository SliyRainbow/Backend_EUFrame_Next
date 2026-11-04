package com.eypasoft.euframe.recommendation.interest.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.recommendation.interest.application.port.in.ManageInterestOptionsUseCase;
import com.eypasoft.euframe.recommendation.interest.application.port.in.ManageInterestsUseCase;
import com.eypasoft.euframe.recommendation.interest.application.query.InterestView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 他选的兴趣与首页的兴趣引导。整组路由在 SecurityConfig 里要求登录。
 *
 * <pre>
 *   GET    /api/recommendations/interests              可选的、选了的、要不要弹引导
 *   PUT    /api/recommendations/interests              {tagIds}：整份改成这些（引导里点「完成」也是它）
 *   PUT    /api/recommendations/interests/onboarding   跳过引导
 *   DELETE /api/recommendations/interests/{tagId}      删掉一个选过的兴趣
 * </pre>
 */
@RestController
@RequestMapping("/api/recommendations/interests")
@Validated
public class InterestController {
    private final ManageInterestsUseCase interests;

    public InterestController(ManageInterestsUseCase interests) {
        this.interests = interests;
    }

    @GetMapping
    public Result<InterestView.Overview> overview(@AuthenticationPrincipal AuthenticatedAccount viewer) {
        return Result.success(interests.overview(userIdOf(viewer)));
    }

    @PutMapping
    public Result<InterestView.Overview> declare(@Valid @RequestBody DeclareRequest request,
                                                 @AuthenticationPrincipal AuthenticatedAccount viewer) {
        return Result.success(interests.declare(userIdOf(viewer), request.tagIds()));
    }

    @PutMapping("/onboarding")
    public Result<Void> skipOnboarding(@AuthenticationPrincipal AuthenticatedAccount viewer) {
        interests.skipOnboarding(userIdOf(viewer));
        return Result.success(null);
    }

    @DeleteMapping("/{tagId}")
    public Result<Void> removeDeclared(@PathVariable @Positive long tagId,
                                       @AuthenticationPrincipal AuthenticatedAccount viewer) {
        interests.removeDeclared(userIdOf(viewer), tagId);
        return Result.success(null);
    }

    /** 上限放宽到选项上限：超出选的兴趣上限的部分由用例忽略，这里只挡明显异常的请求体。 */
    public record DeclareRequest(
            @NotNull @Size(max = ManageInterestOptionsUseCase.MAX_OPTIONS) List<@NotNull @Positive Long> tagIds
    ) { }

    private static long userIdOf(AuthenticatedAccount viewer) {
        if (viewer == null || viewer.getId() == null) throw new BusinessException(401, "请先登录");
        return viewer.getId();
    }
}
