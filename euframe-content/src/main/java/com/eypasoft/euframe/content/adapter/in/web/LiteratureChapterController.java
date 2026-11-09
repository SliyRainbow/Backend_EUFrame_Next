package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiBusinessCode;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.application.port.in.ReadLiteratureChapterUseCase;
import com.eypasoft.euframe.content.application.query.LiteratureChapterView;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 按章读小说正文。章节随作品一起保存、提交、审核（作品编辑接口），这里只负责读：
 * 读者读一章是公开的（与作品详情同一套可见性与分级门禁）；作者编辑时按需加载某一章的正文要求登录。
 */
@RestController
@RequestMapping("/api/content/articles/{articleId}/chapters")
public class LiteratureChapterController {

    private final ReadLiteratureChapterUseCase chapters;
    private final GetViewerContentRatingUseCase viewerRatings;

    public LiteratureChapterController(ReadLiteratureChapterUseCase chapters, GetViewerContentRatingUseCase viewerRatings) {
        this.chapters = chapters;
        this.viewerRatings = viewerRatings;
    }

    /** 分级不足与作品详情同一个业务码：只承认这里有一章分级更高的内容，不带任何正文 */
    @GetMapping("/{chapterId}")
    public ResponseEntity<Result<LiteratureChapterView.ReadableChapter>> read(
            @PathVariable long articleId,
            @PathVariable long chapterId,
            @AuthenticationPrincipal AuthenticatedAccount viewer
    ) {
        Long viewerId = viewer == null ? null : viewer.getId();
        return switch (chapters.read(articleId, chapterId, viewerId, viewerRatings.viewerRating(viewer))) {
            case ReadLiteratureChapterUseCase.Readable readable -> ResponseEntity.ok()
                    .cacheControl(org.springframework.http.CacheControl.noStore()).body(Result.success(readable.chapter()));
            case ReadLiteratureChapterUseCase.RatingRestricted ignored -> ResponseEntity.status(403)
                    .body(Result.error(ApiBusinessCode.RATING_RESTRICTED, "该内容受内容分级限制"));
            case ReadLiteratureChapterUseCase.NotFound ignored -> ResponseEntity.status(404)
                    .body(Result.error(404, "章节不存在或不可访问"));
        };
    }

    @GetMapping("/{chapterId}/edit")
    public ResponseEntity<Result<LiteratureChapterView.ChapterBody>> editable(
            @PathVariable long articleId,
            @PathVariable long chapterId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        if (user == null || user.getId() == null) throw new BusinessException(401, "请先登录");
        return chapters.editable(articleId, chapterId, user.getId())
                .map(chapter -> ResponseEntity.ok(Result.success(chapter)))
                .orElseGet(() -> ResponseEntity.status(404).body(Result.error(404, "章节不存在或无权编辑")));
    }
}
