package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiBusinessCode;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.common.security.ViewerKeyResolver;
import com.eypasoft.euframe.content.application.port.in.CreateContentArticleUseCase;
import com.eypasoft.euframe.content.application.port.in.GetContentArticleDetailUseCase;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.application.port.in.RecordArticleViewUseCase;
import com.eypasoft.euframe.content.application.query.ContentArticleDetailView;
import com.eypasoft.euframe.content.application.query.EditableContentArticleView;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/content/articles")
public class ContentArticleController {

    /**
     * 分级不足时的业务码。前端据此区分「内容不存在」（404）与「分级受限」（403+此码），
     * 后者渲染登录/申请通行证的引导页。响应体不含标题、封面等任何文章信息——
     * 403 只承认「这个 id 上有一篇分级更高的文章」，这点信息换取引导 UX 是刻意的取舍。
     */
    static final int RATING_RESTRICTED_CODE = ApiBusinessCode.RATING_RESTRICTED;

    private final GetContentArticleDetailUseCase detailUseCase;
    private final CreateContentArticleUseCase createUseCase;
    private final GetViewerContentRatingUseCase viewerRatings;
    private final RecordArticleViewUseCase viewRecorder;
    private final ViewerKeyResolver viewerKeys;
    private final com.eypasoft.euframe.common.service.RuntimeSettingsProvider runtimeSettings;

    public ContentArticleController(
            GetContentArticleDetailUseCase detailUseCase,
            CreateContentArticleUseCase createUseCase,
            GetViewerContentRatingUseCase viewerRatings,
            RecordArticleViewUseCase viewRecorder,
            ViewerKeyResolver viewerKeys
    ) {
        this(detailUseCase, createUseCase, viewerRatings, viewRecorder, viewerKeys,
                com.eypasoft.euframe.common.service.RuntimeSettingsProvider.DEFAULTS);
    }

    @Autowired
    public ContentArticleController(
            GetContentArticleDetailUseCase detailUseCase,
            CreateContentArticleUseCase createUseCase,
            GetViewerContentRatingUseCase viewerRatings,
            RecordArticleViewUseCase viewRecorder,
            ViewerKeyResolver viewerKeys,
            com.eypasoft.euframe.common.service.RuntimeSettingsProvider runtimeSettings
    ) {
        this.detailUseCase = detailUseCase;
        this.createUseCase = createUseCase;
        this.viewerRatings = viewerRatings;
        this.viewRecorder = viewRecorder;
        this.viewerKeys = viewerKeys;
        this.runtimeSettings = runtimeSettings == null
                ? com.eypasoft.euframe.common.service.RuntimeSettingsProvider.DEFAULTS
                : runtimeSettings;
    }

    @GetMapping("/{articleId}")
    public ResponseEntity<Result<ContentArticleDetailView>> getDetail(
            @PathVariable long articleId,
            @AuthenticationPrincipal AuthenticatedAccount viewer,
            HttpServletRequest request
    ) {
        // The query gates hidden blocks after its shared snapshot cache; HTTP responses are private.
        return detailUseCase.getPublicDetail(articleId, viewerId(viewer))
                .map(detail -> {
                    if (!readableWhenModuleEnabled(detail, viewer)) {
                        return ResponseEntity.status(403).<Result<ContentArticleDetailView>>body(
                                Result.error(ApiBusinessCode.MODULE_DISABLED, "该内容分区暂未开放"));
                    }
                    if (!readableByRating(detail, viewer)) {
                        return ResponseEntity.status(403).<Result<ContentArticleDetailView>>body(
                                Result.error(RATING_RESTRICTED_CODE, "该内容受内容分级限制"));
                    }
                    // 计数走缓存之外的独立用例：缓存命中同样计一次；403/404 路径不计
                    viewRecorder.recordView(articleId, viewerKeys.resolve(viewerId(viewer), request));
                    return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                            .body(Result.success(detail));
                })
                .orElseGet(() -> ResponseEntity.status(404).body(Result.error(404, "内容不存在或不可访问")));
    }

    private boolean readableWhenModuleEnabled(ContentArticleDetailView detail, AuthenticatedAccount viewer) {
        if (com.eypasoft.euframe.common.service.RuntimeSettingsProvider.FeatureModules
                .of(runtimeSettings).allowsArticleType(detail.type().name())) {
            return true;
        }
        if (viewer == null) {
            return false;
        }
        if (viewer.getId() != null && String.valueOf(viewer.getId()).equals(detail.authorId())) {
            return true;
        }
        String role = viewer.getRole();
        return "ADMIN".equals(role) || "EDITOR".equals(role);
    }

    private boolean readableByRating(ContentArticleDetailView detail, AuthenticatedAccount viewer) {
        // 作者对自己的内容永远可见（与 getEditableDetail 的自查语义一致）
        if (viewer != null && viewer.getId() != null
                && String.valueOf(viewer.getId()).equals(detail.authorId())) {
            return true;
        }
        return viewerRatings.viewerRating(viewer).allows(detail.rating());
    }

    private static Long viewerId(AuthenticatedAccount viewer) {
        return viewer == null ? null : viewer.getId();
    }

    @GetMapping("/{articleId}/edit")
    public ResponseEntity<Result<EditableContentArticleView>> getEditableDetail(
            @PathVariable long articleId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        if (user == null || user.getId() == null) {
            return ResponseEntity.status(401).body(Result.error(401, "请先登录"));
        }
        return detailUseCase.getEditableDetail(articleId, user.getId())
                .map(detail -> ResponseEntity.ok(Result.success(detail)))
                .orElseGet(() -> ResponseEntity.status(404).body(Result.error(404, "文章不存在或无权编辑")));
    }

    @PostMapping
    public ResponseEntity<Result<CreatedArticleResponse>> create(
            @RequestHeader("Idempotency-Key") UUID requestId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody CreateContentArticleRequest request
    ) {
        if (user == null || user.getId() == null) {
            return ResponseEntity.status(401).body(Result.error(401, "请先登录"));
        }
        CreateContentArticleUseCase.CreatedArticle created = createUseCase.create(
                requestId, user.getId(), request.toCommand()
        );
        Result<CreatedArticleResponse> body = Result.success(new CreatedArticleResponse(
                created.articleId(), created.version(), created.replayed()
        ));
        if (created.replayed()) return ResponseEntity.ok(body);
        return ResponseEntity.created(URI.create("/api/content/articles/" + created.articleId())).body(body);
    }

    public record CreatedArticleResponse(String articleId, long version, boolean replayed) { }
}
