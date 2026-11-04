package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.application.port.in.ManageContentUseCase;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.port.out.ContentAdministrationPort;
import com.eypasoft.euframe.content.application.port.out.ContentReviewNotificationPort;
import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;
import com.eypasoft.euframe.content.application.query.ContentAdministrationView;
import com.eypasoft.euframe.content.domain.model.ArticleRevisionStatus;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.cache.annotation.CacheConfig;

/**
 * 审核员对作品的处置：审核送审的作品或修订稿、下架退回、删除、审核员修订。
 *
 * <p>每个操作都先核对审核员看到的版本：作者在审核期间又保存过（作品与修订稿共用一个版本号）、
 * 或别的审核员先处理了，都报冲突让审核员刷新。结论落库后，作者会收到一条附原因的站内通知。</p>
 */
@Service
@CacheConfig(cacheResolver = "revisionCacheResolver")
public class ContentAdministrationService implements ManageContentUseCase {

    private final ContentAdministrationPort content;
    private final ArticleRevisionPort revisions;
    private final ArticleRevisionApplier revisionApplier;
    private final RichTextSanitizerPort sanitizer;
    private final ContentReviewNotificationPort notifications;

    public ContentAdministrationService(
            ContentAdministrationPort content,
            ArticleRevisionPort revisions,
            ArticleRevisionApplier revisionApplier,
            RichTextSanitizerPort sanitizer,
            ContentReviewNotificationPort notifications
    ) {
        this.content = content;
        this.revisions = revisions;
        this.revisionApplier = revisionApplier;
        this.sanitizer = sanitizer;
        this.notifications = notifications;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ContentAdministrationView.Item> list(ArticleStatus status, String keyword, int page, int size) {
        return content.find(status, keyword, new PageWindow(Math.max(0, page - 1), PageSizePolicy.BACKOFFICE.resolve(size)));
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = "content-article", key = "#articleId"),
            @CacheEvict(cacheNames = "content-feed", allEntries = true)
    })
    public void review(long articleId, ReviewDecision decision, String reasonCode, String reason,
                       String internalNote, long expectedVersion, long reviewerId) {
        ContentAdministrationPort.ReviewTarget target = requireTarget(articleId, expectedVersion);
        String code = ReviewInputRules.reasonCode(reasonCode, decision);
        String rejection = decision == ReviewDecision.REJECT ? ReviewInputRules.requireReason(reason) : null;
        String note = ReviewInputRules.truncated(internalNote, ReviewInputRules.MAX_NOTE_LENGTH);
        if (target.status() == ArticleStatus.IN_REVIEW) {
            reviewSubmission(target, decision, code, rejection, note, reviewerId);
        } else if (target.status() == ArticleStatus.PUBLISHED && target.revisionStatus() == ArticleRevisionStatus.IN_REVIEW) {
            reviewRevision(target, decision, code, rejection, note, reviewerId);
        } else {
            throw new BusinessException(409, "这篇稿件现在没有待审核的内容，请刷新后重试");
        }
    }

    private void reviewSubmission(ContentAdministrationPort.ReviewTarget target, ReviewDecision decision,
                                  String code, String rejection, String note, long reviewerId) {
        boolean approve = decision == ReviewDecision.APPROVE;
        ArticleStatus next = approve ? ArticleStatus.PUBLISHED : ArticleStatus.REJECTED;
        if (approve && !content.hasPublishableMedia(target.id(), target.type())) {
            throw new BusinessException(target.type() == ArticleType.LITERATURE
                    ? "这部小说还没有章节，不能通过" : "内容缺少可发布的有效媒体文件");
        }
        if (content.updateReview(target.id(), next, rejection, reviewerId, target.version()) != 1) {
            throw changedDuringReview();
        }
        content.appendReviewEvent(target.id(), reviewerId, decision.name(), ArticleStatus.IN_REVIEW, next,
                code, rejection, note, false);
        notifyAuthor(target, target.title(), approve
                ? ContentReviewNotificationPort.Outcome.APPROVED : ContentReviewNotificationPort.Outcome.REJECTED, rejection);
    }

    /** 修订稿的结论不改作品的状态：通过即替换线上内容，驳回则线上版本照旧 */
    private void reviewRevision(ContentAdministrationPort.ReviewTarget target, ReviewDecision decision,
                                String code, String rejection, String note, long reviewerId) {
        if (decision == ReviewDecision.APPROVE) {
            String title = revisionApplier.apply(target.id(), target.version());
            content.appendReviewEvent(target.id(), reviewerId, decision.name(), ArticleStatus.PUBLISHED,
                    ArticleStatus.PUBLISHED, null, null, note, true);
            notifyAuthor(target, title, ContentReviewNotificationPort.Outcome.REVISION_APPROVED, null);
            return;
        }
        revisions.reject(target.id(), rejection, target.version()).orElseThrow(ContentAdministrationService::changedDuringReview);
        content.appendReviewEvent(target.id(), reviewerId, decision.name(), ArticleStatus.PUBLISHED,
                ArticleStatus.PUBLISHED, code, rejection, note, true);
        notifyAuthor(target, target.title(), ContentReviewNotificationPort.Outcome.REVISION_REJECTED, rejection);
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = "content-article", key = "#articleId"),
            @CacheEvict(cacheNames = "content-feed", allEntries = true)
    })
    public void takeDown(long articleId, String reasonCode, String reason, String internalNote,
                         long expectedVersion, long reviewerId) {
        ContentAdministrationPort.ReviewTarget target = requireTarget(articleId, expectedVersion);
        if (target.status() != ArticleStatus.PUBLISHED) throw new BusinessException(409, "只有已发布的作品可以下架");
        String code = ReviewInputRules.requireReasonCode(reasonCode);
        String rejection = ReviewInputRules.requireReason(reason);
        if (content.takeDown(articleId, rejection, reviewerId, expectedVersion) != 1) throw changedDuringReview();
        // 修订稿留给作者接着改：作品重新送审时它就是送审的内容
        revisions.withdrawFromReview(articleId);
        content.appendReviewEvent(articleId, reviewerId, "TAKE_DOWN", ArticleStatus.PUBLISHED, ArticleStatus.REJECTED,
                code, rejection, ReviewInputRules.truncated(internalNote, ReviewInputRules.MAX_NOTE_LENGTH), false);
        notifyAuthor(target, target.title(), ContentReviewNotificationPort.Outcome.TAKEN_DOWN, rejection);
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = "content-article", key = "#articleId"),
            @CacheEvict(cacheNames = "content-feed", allEntries = true)
    })
    public void delete(long articleId, String reasonCode, String reason, String internalNote,
                       long expectedVersion, long reviewerId) {
        ContentAdministrationPort.ReviewTarget target = requireTarget(articleId, expectedVersion);
        String code = ReviewInputRules.requireReasonCode(reasonCode);
        String rejection = ReviewInputRules.requireReason(reason);
        if (content.softDelete(articleId, expectedVersion) != 1) throw changedDuringReview();
        revisions.delete(articleId);
        content.appendReviewEvent(articleId, reviewerId, "DELETE", target.status(), target.status(),
                code, rejection, ReviewInputRules.truncated(internalNote, ReviewInputRules.MAX_NOTE_LENGTH), false);
        notifyAuthor(target, target.title(), ContentReviewNotificationPort.Outcome.DELETED, rejection);
    }

    private ContentAdministrationPort.ReviewTarget requireTarget(long articleId, long expectedVersion) {
        ContentAdministrationPort.ReviewTarget target = content.findReviewTarget(articleId)
                .orElseThrow(() -> new BusinessException(404, "目标内容不存在或已删除"));
        if (target.version() != expectedVersion) {
            throw new BusinessException(409, "稿件已被修改或由其他审核员处理，请刷新后重试");
        }
        return target;
    }

    private void notifyAuthor(ContentAdministrationPort.ReviewTarget target, String title,
                              ContentReviewNotificationPort.Outcome outcome, String reason) {
        notifications.publish(new ContentReviewNotificationPort.ReviewNotice(
                target.authorId(), target.id(), target.type(), title, outcome, reason
        ));
    }

    private static BusinessException changedDuringReview() {
        return new BusinessException(409, "内容在审核期间已发生变化，请刷新后重试");
    }

    @Override
    @Transactional(readOnly = true)
    public ContentAdministrationView.DashboardCounts dashboardCounts() {
        return new ContentAdministrationView.DashboardCounts(
                content.countAll(),
                content.countReviewQueue(),
                content.countByStatus(ArticleStatus.PUBLISHED),
                content.countByStatus(ArticleStatus.REJECTED),
                content.countByStatus(ArticleStatus.DRAFT),
                content.countByStatus(ArticleStatus.ARCHIVED)
        );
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
        // 审核员修订改的是线上内容；修订稿一通过就会整份替换它，这时改了也白改
        if (target.revisionStatus() == ArticleRevisionStatus.IN_REVIEW)
            throw new BusinessException(409, "这部作品有待审核的修订稿，请先审核修订稿");
        if (target.version() != revision.expectedVersion())
            throw new BusinessException(409, "稿件已被修改，请刷新后重试");
        String title = ReviewInputRules.truncated(revision.title(), 200);
        if (title == null) throw new BusinessException("标题不能为空");
        String summary = ReviewInputRules.truncated(revision.summary(), 500);
        String note = ReviewInputRules.truncated(revision.internalNote(), ReviewInputRules.MAX_NOTE_LENGTH);
        if (note == null) throw new BusinessException("审核员修订必须填写内部说明");
        if (revision.coverAssetId() != null && !content.isUsableReviewImage(articleId, revision.coverAssetId(), reviewerId))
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
        List<Long> bodyImages = sanitizer.embeddedImages(bodyHtml).siteAssetIds();
        for (long assetId : bodyImages) {
            if (!content.isUsableReviewImage(articleId, assetId, reviewerId))
                throw new BusinessException("正文图片必须是作者或当前审核员上传的可用图片");
        }
        if (content.updateReviewRevision(articleId, title, summary, bodyHtml,
                revision.coverAssetId(), revision.expectedVersion()) != 1) {
            throw new BusinessException(409, "内容在修订期间已发生变化，请刷新后重试");
        }
        content.replaceReviewTags(articleId, tags);
        content.replaceReviewAttachments(articleId, attachments);
        content.replaceBodyImages(articleId, bodyImages);
        replacements.forEach(replacement -> content.replaceReviewAsset(
                articleId, replacement.oldAssetId(), replacement.newAssetId()));
        content.appendReviewEvent(articleId, reviewerId, "REVISE", target.status(),
                target.status(), "MODERATOR_REVISION", null, note, false);
        return revision.expectedVersion() + 1;
    }

    private static List<String> normalizeTags(List<String> values) {
        if (values == null) return List.of();
        Set<String> normalizedKeys = new LinkedHashSet<>();
        List<String> normalized = new ArrayList<>();
        for (String value : values) {
            String tag = ReviewInputRules.truncated(value, 60);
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
            String role = ReviewInputRules.truncated(value.role(), 24);
            if (role == null || !Set.of("ATTACHMENT", "SOURCE", "DOWNLOAD", "PROMOTION")
                    .contains(role.toUpperCase(Locale.ROOT)))
                throw new BusinessException("附件用途无效");
            if (!content.isUsableReviewAsset(articleId, value.assetId(), reviewerId))
                throw new BusinessException("附件必须属于作者或当前审核员且已完成上传");
            result.add(new ContentAdministrationPort.ReviewAttachment(value.assetId(),
                    role.toUpperCase(Locale.ROOT), ReviewInputRules.truncated(value.caption(), 500)));
        }
        return List.copyOf(result);
    }
}
