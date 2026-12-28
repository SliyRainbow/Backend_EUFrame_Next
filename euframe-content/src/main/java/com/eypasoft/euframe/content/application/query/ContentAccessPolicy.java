package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.ContentArticleDetailView;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.exception.FailureReason;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.api.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.application.port.out.ArticleAccessReader;
import com.eypasoft.euframe.content.application.port.out.ArticleAccessReader.Subject;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ArticleVisibility;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.List;

/** 内容详情、子资源与互动统一使用的读者访问策略。成员指有效登录账号，分级通行证独立判定。 */
@Service
public class ContentAccessPolicy {
    private final RuntimeSettingsProvider settings;
    private final IdentityAccountDirectory accounts;
    private final GetViewerContentRatingUseCase ratings;
    private final ArticleAccessReader articles;

    public ContentAccessPolicy(RuntimeSettingsProvider settings, IdentityAccountDirectory accounts,
                               GetViewerContentRatingUseCase ratings, ArticleAccessReader articles) {
        this.settings = settings;
        this.accounts = accounts;
        this.ratings = ratings;
        this.articles = articles;
    }

    public List<String> enabledTypes() {
        var modules = RuntimeSettingsProvider.FeatureModules.of(settings);
        return Arrays.stream(ArticleType.values()).filter(type -> modules.allowsArticleType(type.name()))
                .map(ArticleType::name).toList();
    }

    public Reader reader(Long viewerId) {
        var account = viewerId == null ? null : accounts.findById(viewerId).filter(value -> value.active()).orElse(null);
        return new Reader(account == null ? null : account.id(), ratings.viewerRating(account),
                account != null && ("ADMIN".equals(account.role()) || "EDITOR".equals(account.role())));
    }

    public void requireReadable(long articleId, Long viewerId) {
        Subject article = articles.findPublished(articleId).orElseThrow(ContentAccessPolicy::notFound);
        requireReadable(article, reader(viewerId));
    }

    public void requireReadable(ContentArticleDetailView detail, Long viewerId) {
        requireReadable(new Subject(Long.parseLong(detail.authorId()), detail.type(), detail.visibility(), detail.rating()), reader(viewerId));
    }

    public boolean canRead(long articleId, Long viewerId) {
        try {
            requireReadable(articleId, viewerId);
            return true;
        } catch (BusinessException exception) {
            int status = exception.getStatus();
            if (status == 401 || status == 404 || exception.getReason().equals(FailureReason.MODULE_DISABLED)
                    || exception.getReason().equals(FailureReason.RATING_RESTRICTED)) return false;
            throw exception;
        }
    }

    /** 共享媒体的全部作品来源一次读取，避免按引用逐个查询账号和作品权限。 */
    public java.util.Set<Long> readableIds(java.util.Collection<Long> articleIds, Long viewerId) {
        if (articleIds.isEmpty()) return java.util.Set.of();
        Reader viewer = reader(viewerId);
        var enabled = RuntimeSettingsProvider.FeatureModules.of(settings);
        java.util.Set<Long> result = new java.util.HashSet<>();
        articles.findPublished(articleIds).forEach((id, subject) -> {
            if (decision(subject, viewer, enabled) == Access.ALLOWED) result.add(id);
        });
        return java.util.Set.copyOf(result);
    }

    /** 一次读取作品权限元数据，同时判定当前查看者与匿名访客的可读作品集合。 */
    public ReadableArticleIds readableIdsWithGuest(java.util.Collection<Long> articleIds, Long viewerId,
                                                   ContentRating guestRating) {
        if (articleIds.isEmpty()) return new ReadableArticleIds(java.util.Set.of(), java.util.Set.of());
        Reader viewer = reader(viewerId);
        Reader guest = new Reader(null, guestRating == null ? ContentRating.GENERAL : guestRating, false);
        var enabled = RuntimeSettingsProvider.FeatureModules.of(settings);
        java.util.Set<Long> viewerResult = new java.util.HashSet<>();
        java.util.Set<Long> guestResult = new java.util.HashSet<>();
        articles.findPublished(articleIds).forEach((id, subject) -> {
            if (decision(subject, viewer, enabled) == Access.ALLOWED) viewerResult.add(id);
            if (decision(subject, guest, enabled) == Access.ALLOWED) guestResult.add(id);
        });
        return new ReadableArticleIds(java.util.Set.copyOf(viewerResult), java.util.Set.copyOf(guestResult));
    }

    public record ReadableArticleIds(java.util.Set<Long> forViewer, java.util.Set<Long> forGuest) { }

    private void requireReadable(Subject article, Reader viewer) {
        switch (decision(article, viewer, RuntimeSettingsProvider.FeatureModules.of(settings))) {
            case ALLOWED -> { }
            case PRIVATE -> throw notFound();
            case SIGN_IN -> throw new BusinessException(401, "api.authentication_required", "请先登录后阅读该作品");
            case MODULE -> throw new BusinessException(FailureReason.MODULE_DISABLED, "content.module_disabled", "该内容分区暂未开放");
            case RATING -> throw new BusinessException(FailureReason.RATING_RESTRICTED, "content.rating_restricted", "该内容受内容分级限制");
        }
    }

    private static Access decision(Subject article, Reader viewer, RuntimeSettingsProvider.FeatureModules modules) {
        boolean privileged = viewer.moderator() || (viewer.userId() != null && viewer.userId() == article.authorId());
        if (privileged) return Access.ALLOWED;
        if (article.visibility() == ArticleVisibility.PRIVATE) return Access.PRIVATE;
        if (article.visibility() == ArticleVisibility.MEMBERS_ONLY && viewer.userId() == null) return Access.SIGN_IN;
        if (!modules.allowsArticleType(article.type().name())) return Access.MODULE;
        return viewer.rating().allows(article.rating()) ? Access.ALLOWED : Access.RATING;
    }

    private enum Access { ALLOWED, PRIVATE, SIGN_IN, MODULE, RATING }

    private static BusinessException notFound() { return new BusinessException(404, "内容不存在或不可访问"); }

    public record Reader(Long userId, ContentRating rating, boolean moderator) { }
}
