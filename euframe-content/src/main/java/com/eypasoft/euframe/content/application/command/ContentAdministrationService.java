package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.application.port.in.ManageContentUseCase;
import com.eypasoft.euframe.content.application.port.out.ContentAdministrationPort;
import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;
import com.eypasoft.euframe.content.application.query.ContentAdministrationView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import org.springframework.data.domain.Page;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

@Service
public class ContentAdministrationService implements ManageContentUseCase {
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;

    private final ContentAdministrationPort content;
    private final RichTextSanitizerPort sanitizer;

    public ContentAdministrationService(ContentAdministrationPort content, RichTextSanitizerPort sanitizer) {
        this.content = content;
        this.sanitizer = sanitizer;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ContentAdministrationView.ReviewDetail> reviewDetail(long articleId) {
        return content.findReviewDetail(articleId).map(detail -> {
            ArrayList<String> risks = new ArrayList<>(detail.riskFlags());
            if ((detail.type() == com.eypasoft.euframe.content.domain.model.ArticleType.VIDEO
                    || detail.type() == com.eypasoft.euframe.content.domain.model.ArticleType.MUSIC)
                    && detail.media().isEmpty()) risks.add("MISSING_REQUIRED_MEDIA");
            if (detail.media().stream().anyMatch(media -> !"READY".equals(media.status())))
                risks.add("MEDIA_NOT_READY");
            if (detail.summary() == null || detail.summary().isBlank()) risks.add("EMPTY_SUMMARY");
            return new ContentAdministrationView.ReviewDetail(
                    detail.id(), detail.authorId(), detail.authorUsername(), detail.authorNickname(),
                    detail.authorSubmissionCount(), detail.authorRejectedCount(), detail.title(), detail.summary(),
                    detail.bodyHtml(), detail.type(), detail.status(), detail.visibility(), detail.contentRating(),
                    detail.version(), detail.createdAt(), detail.updatedAt(), detail.rejectionReason(),
                    detail.coverAssetId(), detail.coverUrl(), detail.tags(), detail.media(), detail.history(), List.copyOf(risks));
        });
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ContentAdministrationView.Item> list(ArticleStatus status, String keyword, int page, int size) {
        int pageIndex = Math.max(0, page - 1);
        int pageSize = size < 1 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        Page<ContentAdministrationView.Item> result = content.find(status, keyword, PageRequest.of(pageIndex, pageSize,
                Sort.by(Sort.Direction.DESC, "createdAt")));
        return new PageResult<>(result.getContent(), result.getTotalElements(), result.getTotalPages(),
                result.getNumber(), result.getSize(), result.isFirst(), result.isLast(), result.isEmpty(),
                result.getNumberOfElements());
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = "content-article", key = "#articleId"),
            @CacheEvict(cacheNames = "content-feed", allEntries = true)
    })
    public void review(long articleId, ReviewDecision decision, String reasonCode, String reason,
                       String internalNote, long expectedVersion, long reviewerId) {
        ContentAdministrationPort.ReviewTarget target = content.findReviewTarget(articleId)
                .orElseThrow(() -> new BusinessException(404, "目标内容不存在或已删除"));
        if (target.status() != ArticleStatus.IN_REVIEW)
            throw new BusinessException(409, "只有待审核稿件可以执行审核操作");
        if (target.version() != expectedVersion)
            throw new BusinessException(409, "稿件已被修改或由其他审核员处理，请刷新后重试");
        ArticleStatus nextStatus = decision == ReviewDecision.APPROVE
                ? ArticleStatus.PUBLISHED : ArticleStatus.REJECTED;
        if (nextStatus == ArticleStatus.PUBLISHED && !content.hasPublishableMedia(articleId, target.type())) {
            throw new BusinessException("内容缺少可发布的有效媒体文件");
        }
        String normalizedReasonCode = normalizeReasonCode(reasonCode, decision);
        String rejectionReason = nextStatus == ArticleStatus.REJECTED ? requireReason(reason) : null;
        if (content.updateReview(articleId, nextStatus, rejectionReason, reviewerId, expectedVersion) != 1) {
            throw new BusinessException(409, "内容在审核期间已发生变化，请刷新后重试");
        }
        content.appendReviewEvent(articleId, reviewerId, decision.name(), target.status(), nextStatus,
                normalizedReasonCode, rejectionReason, normalize(internalNote, 1000));
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = "content-article", key = "#articleId"),
            @CacheEvict(cacheNames = "content-feed", allEntries = true)
    })
    public long revise(long articleId, ReviewRevision revision, long reviewerId) {
        if (revision == null) throw new BusinessException("修订内容不能为空");
        ContentAdministrationPort.ReviewTarget target = content.findReviewTarget(articleId)
                .orElseThrow(() -> new BusinessException(404, "目标内容不存在或已删除"));
        if (target.status() != ArticleStatus.IN_REVIEW && target.status() != ArticleStatus.PUBLISHED)
            throw new BusinessException(409, "只有待审核或已发布稿件可以由审核员修订");
        if (target.version() != revision.expectedVersion())
            throw new BusinessException(409, "稿件已被修改，请刷新后重试");
        String title = normalize(revision.title(), 200);
        if (title == null) throw new BusinessException("标题不能为空");
        String summary = normalize(revision.summary(), 500);
        String note = normalize(revision.internalNote(), 1000);
        if (note == null) throw new BusinessException("审核员修订必须填写内部说明");
        if (revision.coverAssetId() != null && !content.isUsableReviewCover(articleId, revision.coverAssetId(), reviewerId))
            throw new BusinessException("封面必须是作者或当前审核员上传的可用图片");
        List<String> tags = normalizeTags(revision.tags());
        List<ContentAdministrationPort.ReviewAttachment> attachments = normalizeAttachments(
                articleId, reviewerId, revision.attachments());
        List<MediaReplacement> replacements = revision.mediaReplacements() == null
                ? List.of() : revision.mediaReplacements();
        Set<Long> replacedAssets = new LinkedHashSet<>();
        Set<Long> replacementTargets = new LinkedHashSet<>();
        for (MediaReplacement replacement : replacements) {
            if (replacement == null || replacement.oldAssetId() <= 0 || replacement.newAssetId() <= 0)
                throw new BusinessException("媒体替换参数无效");
            if (!replacedAssets.add(replacement.oldAssetId()))
                throw new BusinessException("同一个媒体文件不能在一次修订中重复替换");
            if (!replacementTargets.add(replacement.newAssetId()))
                throw new BusinessException("同一个新媒体文件不能在一次修订中替换多个引用");
            if (!content.isCompatibleReviewReplacement(articleId, replacement.oldAssetId(),
                    replacement.newAssetId(), reviewerId))
                throw new BusinessException("替换文件必须属于作者或当前审核员、已就绪且媒体类型一致");
        }
        String bodyHtml = sanitizer.sanitize(revision.bodyHtml());
        if (content.updateReviewRevision(articleId, title, summary, bodyHtml,
                revision.coverAssetId(), revision.expectedVersion()) != 1) {
            throw new BusinessException(409, "内容在修订期间已发生变化，请刷新后重试");
        }
        content.replaceReviewTags(articleId, tags);
        content.replaceReviewAttachments(articleId, attachments);
        replacements.forEach(replacement -> content.replaceReviewAsset(
                articleId, replacement.oldAssetId(), replacement.newAssetId()));
        content.appendReviewEvent(articleId, reviewerId, "REVISE", target.status(),
                target.status(), "MODERATOR_REVISION", null, note);
        return revision.expectedVersion() + 1;
    }

    @Override
    @Transactional(readOnly = true)
    public ContentAdministrationView.DashboardCounts dashboardCounts() {
        return new ContentAdministrationView.DashboardCounts(
                content.countAll(),
                content.countByStatus(ArticleStatus.IN_REVIEW),
                content.countByStatus(ArticleStatus.PUBLISHED),
                content.countByStatus(ArticleStatus.REJECTED),
                content.countByStatus(ArticleStatus.DRAFT),
                content.countByStatus(ArticleStatus.ARCHIVED)
        );
    }

    private static String normalizeReason(String reason) {
        if (reason == null || reason.isBlank()) return null;
        String normalized = reason.trim();
        return normalized.length() <= 500 ? normalized : normalized.substring(0, 500);
    }

    private static String requireReason(String reason) {
        String normalized = normalizeReason(reason);
        if (normalized == null) throw new BusinessException("驳回稿件必须填写具体原因");
        return normalized;
    }

    private static String normalizeReasonCode(String code, ReviewDecision decision) {
        if (decision == ReviewDecision.APPROVE) return null;
        String normalized = normalize(code, 64);
        if (normalized == null) throw new BusinessException("驳回稿件必须选择原因分类");
        return normalized.toUpperCase(java.util.Locale.ROOT);
    }

    private static String normalize(String value, int max) {
        if (value == null || value.isBlank()) return null;
        String normalized = value.trim();
        return normalized.length() <= max ? normalized : normalized.substring(0, max);
    }

    private static List<String> normalizeTags(List<String> values) {
        if (values == null) return List.of();
        Set<String> normalizedKeys = new LinkedHashSet<>();
        List<String> normalized = new ArrayList<>();
        for (String value : values) {
            String tag = normalize(value, 60);
            if (tag != null && normalizedKeys.add(tag.toLowerCase(Locale.ROOT))) normalized.add(tag);
        }
        if (normalized.size() > 30) throw new BusinessException("标签最多 30 个");
        return List.copyOf(normalized);
    }

    private List<ContentAdministrationPort.ReviewAttachment> normalizeAttachments(
            long articleId, long reviewerId, List<ReviewAttachment> values) {
        if (values == null) return List.of();
        if (values.size() > 100) throw new BusinessException("附件最多 100 个");
        Set<Long> assetIds = new LinkedHashSet<>();
        List<ContentAdministrationPort.ReviewAttachment> result = new ArrayList<>();
        for (ReviewAttachment value : values) {
            if (value == null || value.assetId() <= 0 || !assetIds.add(value.assetId()))
                throw new BusinessException("附件素材无效或重复");
            String role = normalize(value.role(), 24);
            if (role == null || !Set.of("ATTACHMENT", "SOURCE", "DOWNLOAD", "PROMOTION")
                    .contains(role.toUpperCase(Locale.ROOT)))
                throw new BusinessException("附件用途无效");
            if (!content.isUsableReviewAsset(articleId, value.assetId(), reviewerId))
                throw new BusinessException("附件必须属于作者或当前审核员且已完成上传");
            result.add(new ContentAdministrationPort.ReviewAttachment(value.assetId(),
                    role.toUpperCase(Locale.ROOT), normalize(value.caption(), 500)));
        }
        return List.copyOf(result);
    }
}
