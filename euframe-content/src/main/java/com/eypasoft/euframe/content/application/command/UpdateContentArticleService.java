package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.application.port.in.UpdateContentArticleUseCase;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.port.out.LiteratureChapterReader;
import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;
import com.eypasoft.euframe.content.application.port.out.UpdateContentArticlePort;
import com.eypasoft.euframe.content.application.query.LiteratureChapterView;
import com.eypasoft.euframe.content.api.model.ArticleRevisionStatus;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.cache.annotation.CacheConfig;

/**
 * 作者编辑自己的作品：写在作品本身，还是写进修订稿，由作品此刻是否对读者公开决定。
 *
 * <pre>
 *   作品状态        保存（草稿）          提交
 *   未发布/已驳回    作品 → 草稿           作品 → 待审（免审时直接发布）
 *   待审            作品 → 草稿（撤回）    作品 → 待审（换成新内容重新排队）
 *   已发布          修订稿 → 草稿          修订稿 → 待审（免审时直接替换线上内容）
 * </pre>
 *
 * <p>作品被下架退回后可能还留着修订稿：作者看到、改的是修订稿里那一版，下一次保存把它并回作品本身。</p>
 */
@Service
@CacheConfig(cacheResolver = "revisionCacheResolver")
public class UpdateContentArticleService implements UpdateContentArticleUseCase {

    private final UpdateContentArticlePort updatePort;
    private final ArticleRevisionPort revisions;
    private final ContentArticleWriteModelPreparer writeModelPreparer;
    private final RuntimeSettingsProvider runtimeSettings;
    private final LiteratureChapterReader chapterReader;
    private final RichTextSanitizerPort sanitizer;
    private final Clock clock;

    @Autowired
    public UpdateContentArticleService(
            UpdateContentArticlePort updatePort,
            ArticleRevisionPort revisions,
            ContentArticleWriteModelPreparer writeModelPreparer,
            RuntimeSettingsProvider runtimeSettings,
            LiteratureChapterReader chapterReader,
            RichTextSanitizerPort sanitizer
    ) {
        this(updatePort, revisions, writeModelPreparer, runtimeSettings, chapterReader, sanitizer, Clock.systemUTC());
    }

    UpdateContentArticleService(
            UpdateContentArticlePort updatePort,
            ArticleRevisionPort revisions,
            ContentArticleWriteModelPreparer writeModelPreparer,
            RuntimeSettingsProvider runtimeSettings,
            Clock clock
    ) {
        this(updatePort, revisions, writeModelPreparer, runtimeSettings, null, null, clock);
    }

    UpdateContentArticleService(
            UpdateContentArticlePort updatePort,
            ArticleRevisionPort revisions,
            ContentArticleWriteModelPreparer writeModelPreparer,
            RuntimeSettingsProvider runtimeSettings,
            LiteratureChapterReader chapterReader,
            RichTextSanitizerPort sanitizer,
            Clock clock
    ) {
        this.updatePort = updatePort;
        this.revisions = revisions;
        this.writeModelPreparer = writeModelPreparer;
        this.runtimeSettings = runtimeSettings;
        this.chapterReader = chapterReader;
        this.sanitizer = sanitizer;
        this.clock = clock;
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = "content-article", key = "#articleId"),
            @CacheEvict(cacheNames = "content-feed", allEntries = true)
    })
    public UpdatedArticle update(long articleId, long actorId, long expectedVersion, CreateContentArticleCommand command) {
        Objects.requireNonNull(command, "command");
        UpdateContentArticlePort.ArticleEditState current = editableState(articleId, actorId, expectedVersion);
        if (command.type() == null || command.content() == null || command.type() != command.content().type()) {
            throw new BusinessException("文章类型与内容结构不一致");
        }
        if (command.type() != current.type()) throw new BusinessException("文章类型创建后不能修改");
        boolean submit = isSubmission(command.status());
        boolean reviewRequired = runtimeSettings.requireReviewBeforePublish();

        Optional<ArticleRevisionPort.StoredRevision> storedRevision = current.hasRevision()
                ? revisions.find(articleId)
                : Optional.empty();
        CreateContentArticleCommand content = storedRevision
                .map(revision -> ArticleRevisionContent.carryOverChapterBodies(command, revision.content()))
                .orElse(command);
        Set<Long> retainedAssets = new LinkedHashSet<>(current.downloadAssetIds());
        storedRevision.ifPresent(revision ->
                retainedAssets.addAll(ArticleRevisionContent.referencedAssetIds(revision.content(), sanitizer)));
        ContentArticleWriteModelPreparer.ExistingContent existing =
                ContentArticleWriteModelPreparer.ExistingContent.of(current.blankChapterIds(), retainedAssets);

        if (current.status() == ArticleStatus.PUBLISHED && (!submit || reviewRequired)) {
            ContentArticleWriteModel model = writeModelPreparer.prepareForWrite(
                    content, actorId, submit ? ArticleStatus.IN_REVIEW : ArticleStatus.DRAFT, current.publishedAt(), existing
            );
            Map<Long, String> liveChapterBodies = loadLiveChapterBodies(articleId, model);
            long version = revisions.save(articleId, actorId, expectedVersion,
                            ArticleRevisionContent.normalized(content, model, liveChapterBodies),
                            submit ? ArticleRevisionStatus.IN_REVIEW : ArticleRevisionStatus.DRAFT)
                    .orElseThrow(UpdateContentArticleService::editedElsewhere);
            return new UpdatedArticle(Long.toString(articleId), version);
        }

        ArticleStatus status = !submit ? ArticleStatus.DRAFT
                : reviewRequired ? ArticleStatus.IN_REVIEW : ArticleStatus.PUBLISHED;
        Instant publishedAt = current.publishedAt();
        if (status == ArticleStatus.PUBLISHED && publishedAt == null) publishedAt = clock.instant();
        ContentArticleWriteModel model = writeModelPreparer.prepareForWrite(content, actorId, status, publishedAt, existing);
        long version = updatePort.update(articleId, actorId, expectedVersion, model);
        if (current.hasRevision()) revisions.delete(articleId);
        return new UpdatedArticle(Long.toString(articleId), version);
    }

    @Override
    @Transactional
    public long discardRevision(long articleId, long actorId, long expectedVersion) {
        editableState(articleId, actorId, expectedVersion);
        return revisions.discard(articleId, actorId, expectedVersion)
                .orElseThrow(() -> new BusinessException(409, "这部作品没有修订稿，或已在别处改过，请刷新后重试"));
    }

    private UpdateContentArticlePort.ArticleEditState editableState(long articleId, long actorId, long expectedVersion) {
        if (articleId <= 0) throw new BusinessException("文章 ID 无效");
        if (actorId <= 0) throw new BusinessException(401, "请先登录");
        if (expectedVersion < 0) throw new BusinessException("expectedVersion 不能为负数");
        UpdateContentArticlePort.ArticleEditState current = updatePort.findState(articleId)
                .orElseThrow(() -> new BusinessException(404, "文章不存在"));
        if (current.authorId() != actorId) throw new BusinessException(403, "无权编辑他人的文章");
        if (current.version() != expectedVersion) throw editedElsewhere();
        return current;
    }

    /** 作者只能保存或提交；审核结论、下架由审核员给出 */
    private static boolean isSubmission(ArticleStatus requested) {
        if (requested == null || requested == ArticleStatus.DRAFT) return false;
        if (requested == ArticleStatus.PUBLISHED) return true;
        throw new BusinessException("编辑作品时只能保存草稿或提交");
    }

    private Map<Long, String> loadLiveChapterBodies(long articleId, ContentArticleWriteModel model) {
        if (chapterReader == null || !(model.content() instanceof ContentArticleWriteModel.LiteratureWriteModel prepared)) {
            return Map.of();
        }
        List<Long> candidateIds = prepared.chapters().stream()
                .filter(ch -> ch.chapterId() != null && ch.text() != null)
                .map(ContentArticleWriteModel.LiteratureChapterWriteModel::chapterId)
                .distinct()
                .toList();
        if (candidateIds.isEmpty()) return Map.of();
        Map<Long, String> bodies = new HashMap<>();
        for (LiteratureChapterView.ChapterBody item : chapterReader.findBodies(articleId, candidateIds)) {
            bodies.put(Long.parseLong(item.id()), item.bodyHtml());
        }
        return bodies;
    }

    private static BusinessException editedElsewhere() {
        return new BusinessException(409, "文章已被其他编辑更新，请刷新后重试");
    }
}
