package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.application.port.in.UpdateContentArticleUseCase;
import com.eypasoft.euframe.content.application.port.out.UpdateContentArticlePort;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

@Service
public class UpdateContentArticleService implements UpdateContentArticleUseCase {

    private final UpdateContentArticlePort updatePort;
    private final ContentArticleWriteModelPreparer writeModelPreparer;
    private final RuntimeSettingsProvider runtimeSettings;
    private final Clock clock;

    @Autowired
    public UpdateContentArticleService(
            UpdateContentArticlePort updatePort,
            ContentArticleWriteModelPreparer writeModelPreparer,
            RuntimeSettingsProvider runtimeSettings
    ) {
        this(updatePort, writeModelPreparer, runtimeSettings, Clock.systemUTC());
    }

    UpdateContentArticleService(
            UpdateContentArticlePort updatePort,
            ContentArticleWriteModelPreparer writeModelPreparer,
            RuntimeSettingsProvider runtimeSettings,
            Clock clock
    ) {
        this.updatePort = updatePort;
        this.writeModelPreparer = writeModelPreparer;
        this.runtimeSettings = runtimeSettings;
        this.clock = clock;
    }

    @Override
    @Caching(evict = {
            @CacheEvict(cacheNames = "content-article", key = "#articleId"),
            @CacheEvict(cacheNames = "content-feed", allEntries = true)
    })
    public UpdatedArticle update(long articleId, long actorId, long expectedVersion, CreateContentArticleCommand command) {
        if (articleId <= 0) throw new BusinessException("文章 ID 无效");
        if (actorId <= 0) throw new BusinessException(401, "请先登录");
        if (expectedVersion < 0) throw new BusinessException("expectedVersion 不能为负数");
        Objects.requireNonNull(command, "command");
        UpdateContentArticlePort.ArticleEditState current = updatePort.findState(articleId)
                .orElseThrow(() -> new BusinessException(404, "文章不存在"));
        if (current.authorId() != actorId) throw new BusinessException(403, "无权编辑他人的文章");
        if (current.version() != expectedVersion) throw new BusinessException(409, "文章已被其他编辑更新，请刷新后重试");
        if (command.type() == null || command.content() == null || command.type() != command.content().type()) {
            throw new BusinessException("文章类型与内容结构不一致");
        }
        if (command.type() != current.type()) throw new BusinessException("文章类型创建后不能修改");

        ArticleStatus effectiveStatus = effectiveStatus(command.status(), current.status());
        Instant publishedAt = current.publishedAt();
        if (effectiveStatus == ArticleStatus.PUBLISHED && publishedAt == null) publishedAt = clock.instant();
        ContentArticleWriteModel model = writeModelPreparer.prepareForWrite(
                command, actorId, effectiveStatus, publishedAt, true
        );
        long version = updatePort.update(articleId, actorId, expectedVersion, model);
        return new UpdatedArticle(Long.toString(articleId), version);
    }

    private ArticleStatus effectiveStatus(ArticleStatus requested, ArticleStatus current) {
        ArticleStatus target = requested == null ? current : requested;
        return switch (target) {
            case DRAFT -> ArticleStatus.DRAFT;
            case PUBLISHED -> runtimeSettings.requireReviewBeforePublish()
                    ? ArticleStatus.IN_REVIEW : ArticleStatus.PUBLISHED;
            case ARCHIVED -> ArticleStatus.ARCHIVED;
            case IN_REVIEW, REJECTED -> throw new BusinessException("用户编辑接口不能直接设置该审核状态");
        };
    }
}
