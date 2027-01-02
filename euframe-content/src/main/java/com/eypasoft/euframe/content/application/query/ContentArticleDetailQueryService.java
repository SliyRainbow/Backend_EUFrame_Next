package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.ContentArticleDetailView;

import com.eypasoft.euframe.content.application.port.in.GetContentArticleDetailUseCase;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.port.out.ContentArticleReader;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Service
public class ContentArticleDetailQueryService implements GetContentArticleDetailUseCase {

    private final ContentArticleReader articleReader;
    private final ArticleDetailViewAssembler detailViews;
    private final ArticleRevisionPort revisions;
    private final ArticleRevisionViewAssembler revisionViews;
    private final CachedContentArticleDetails cachedDetails;
    private final ContentBodyAccessService bodyAccess;
    private final ContentAccessPolicy access;

    public ContentArticleDetailQueryService(
            ContentArticleReader articleReader,
            ArticleDetailViewAssembler detailViews,
            ArticleRevisionPort revisions,
            ArticleRevisionViewAssembler revisionViews,
            CachedContentArticleDetails cachedDetails,
            ContentBodyAccessService bodyAccess,
            ContentAccessPolicy access
    ) {
        this.articleReader = articleReader;
        this.detailViews = detailViews;
        this.revisions = revisions;
        this.revisionViews = revisionViews;
        this.cachedDetails = cachedDetails;
        this.bodyAccess = bodyAccess;
        this.access = access;
    }

    @Override
    public Optional<ContentArticleDetailView> getPublicDetail(long articleId, Long viewerId) {
        return cachedDetails.read(articleId).map(detail -> {
            access.requireReadable(detail, viewerId);
            long authorId = Long.parseLong(detail.authorId());
            ContentBodyAccessService.GrantResolver resolver = bodyAccess.resolver(viewerId);
            return detail.withBodyHtml(resolver.readable(articleId, authorId, detail.bodyHtml()))
                    .withDownloads(resolver.downloads(articleId, authorId, detail.downloads()));
        });
    }

    /** 作者打开编辑器：有修订稿就编辑修订稿里那一版，线上版本留给读者 */
    @Override
    @Transactional(readOnly = true)
    public Optional<EditableContentArticleView> getEditableDetail(long articleId, long actorId) {
        if (articleId <= 0 || actorId <= 0) return Optional.empty();
        return articleReader.findById(articleId)
                .filter(article -> article.authorId() == actorId)
                .map(article -> {
                    Optional<ArticleRevisionPort.StoredRevision> revision = revisions.find(articleId);
                    ContentArticleDetailView view = revision
                            .map(stored -> revisionViews.assemble(
                                    article, stored.content(), detailViews.author(article), stored.updatedAt()))
                            .orElseGet(() -> detailViews.assembleComplete(article));
                    return new EditableContentArticleView(
                            view, article.rejectionReason(), revision.map(EditableContentArticleView.RevisionView::of).orElse(null)
                    );
                });
    }
}
