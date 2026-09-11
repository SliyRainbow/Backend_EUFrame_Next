package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.port.in.CreateContentArticleUseCase;
import com.eypasoft.euframe.content.application.port.in.GetContentArticleDetailUseCase;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.application.port.in.RecordArticleViewUseCase;
import com.eypasoft.euframe.content.application.query.ContentArticleDetailView;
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
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

@RestController
@RequestMapping("/api/content/articles")
public class ContentArticleController {

    /**
     * 分级不足时的业务码。前端据此区分「内容不存在」（404）与「分级受限」（403+此码），
     * 后者渲染登录/申请通行证的引导页。响应体不含标题、封面等任何文章信息——
     * 403 只承认「这个 id 上有一篇分级更高的文章」，这点信息换取引导 UX 是刻意的取舍。
     */
    static final int RATING_RESTRICTED_CODE = 40331;

    private final GetContentArticleDetailUseCase detailUseCase;
    private final CreateContentArticleUseCase createUseCase;
    private final GetViewerContentRatingUseCase viewerRatings;
    private final RecordArticleViewUseCase viewRecorder;

    public ContentArticleController(
            GetContentArticleDetailUseCase detailUseCase,
            CreateContentArticleUseCase createUseCase,
            GetViewerContentRatingUseCase viewerRatings,
            RecordArticleViewUseCase viewRecorder
    ) {
        this.detailUseCase = detailUseCase;
        this.createUseCase = createUseCase;
        this.viewerRatings = viewerRatings;
        this.viewRecorder = viewRecorder;
    }

    @GetMapping("/{articleId}")
    public ResponseEntity<Result<ContentArticleDetailView>> getDetail(
            @PathVariable long articleId,
            @AuthenticationPrincipal AuthenticatedAccount viewer,
            HttpServletRequest request
    ) {
        // 分级门禁在缓存之后判：content-article 缓存按 articleId 存完整视图（含 rating），
        // 这里对取出的视图做查看者相关的判定，缓存键不必带身份
        return detailUseCase.getPublicDetail(articleId)
                .map(detail -> {
                    if (!readableByRating(detail, viewer)) {
                        return ResponseEntity.status(403).<Result<ContentArticleDetailView>>body(
                                Result.error(RATING_RESTRICTED_CODE, "该内容受内容分级限制"));
                    }
                    // 计数走缓存之外的独立用例：缓存命中同样计一次；403/404 路径不计
                    viewRecorder.recordView(articleId, viewKey(viewer, request));
                    return ResponseEntity.ok(Result.success(detail));
                })
                .orElseGet(() -> ResponseEntity.status(404).body(Result.error(404, "内容不存在或不可访问")));
    }

    private boolean readableByRating(ContentArticleDetailView detail, AuthenticatedAccount viewer) {
        // 作者对自己的内容永远可见（与 getEditableDetail 的自查语义一致）
        if (viewer != null && viewer.getId() != null
                && String.valueOf(viewer.getId()).equals(detail.authorId())) {
            return true;
        }
        return viewerRatings.viewerRating(viewer).allows(detail.rating());
    }

    /** 浏览去重 key：登录用户按 id，游客按客户端 IP 哈希（不落明文 IP）。 */
    private static String viewKey(AuthenticatedAccount viewer, HttpServletRequest request) {
        if (viewer != null && viewer.getId() != null && viewer.getId() > 0) {
            return "u" + viewer.getId();
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        String ip = forwarded != null && !forwarded.isBlank()
                ? forwarded.split(",")[0].trim()
                : request.getRemoteAddr();
        if (ip == null || ip.isBlank()) return null;
        return "ip:" + sha256Hex(ip).substring(0, 32);
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    @GetMapping("/{articleId}/edit")
    public ResponseEntity<Result<ContentArticleDetailView>> getEditableDetail(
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
