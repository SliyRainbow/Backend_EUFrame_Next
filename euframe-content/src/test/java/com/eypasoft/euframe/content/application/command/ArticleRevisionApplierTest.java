package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.port.out.UpdateContentArticlePort;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.eypasoft.euframe.content.domain.model.ArticleRevisionStatus;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.GalleryLayout;

/** 修订稿通过：以作者的身份再校验一遍、按已发布写到作品上，发布时间不变，然后删掉修订稿 */
class ArticleRevisionApplierTest {

    private static final Instant PUBLISHED_AT = Instant.parse("2026-09-01T00:00:00Z");

    private final UpdateContentArticlePort articles = mock(UpdateContentArticlePort.class);
    private final ArticleRevisionPort revisions = mock(ArticleRevisionPort.class);
    private final ContentArticleWriteModelPreparer preparer = mock(ContentArticleWriteModelPreparer.class);
    private final ArticleRevisionApplier applier = new ArticleRevisionApplier(articles, revisions, preparer);

    @Test
    void appliesTheRevisionAsTheAuthorAndKeepsThePublicationTime() {
        state(4);
        CreateContentArticleCommand proposed = command();
        revision(ArticleRevisionStatus.IN_REVIEW, proposed);
        ContentArticleWriteModel model = model("改后的标题");
        when(preparer.prepareForWrite(eq(proposed), eq(9L), eq(ArticleStatus.PUBLISHED), eq(PUBLISHED_AT), any())).thenReturn(model);

        assertEquals("改后的标题", applier.apply(7, 4));

        verify(articles).update(7, 9, 4, model);
        verify(revisions).delete(7);
    }

    @Test
    void refusesWhenNothingIsInReviewOrTheVersionMoved() {
        state(4);
        revision(ArticleRevisionStatus.DRAFT, command());

        assertEquals(409, assertThrows(BusinessException.class, () -> applier.apply(7, 4)).getStatus());
        assertEquals(409, assertThrows(BusinessException.class, () -> applier.apply(7, 3)).getStatus());
        verify(articles, never()).update(anyLong(), anyLong(), anyLong(), any());
        verify(revisions, never()).delete(anyLong());
    }

    private void state(long version) {
        when(articles.findState(7)).thenReturn(Optional.of(new UpdateContentArticlePort.ArticleEditState(
                7, 9, ArticleType.GALLERY, ArticleStatus.PUBLISHED, PUBLISHED_AT, version, Set.of(), true)));
    }

    private void revision(ArticleRevisionStatus status, CreateContentArticleCommand content) {
        when(revisions.find(7)).thenReturn(Optional.of(new ArticleRevisionPort.StoredRevision(status, content, null, null, PUBLISHED_AT)));
    }

    private static CreateContentArticleCommand command() {
        return new CreateContentArticleCommand(
                ArticleType.GALLERY, null, ArticleVisibility.PUBLIC, null, "改后的标题", null, "", null,
                ContentRating.GENERAL, List.of(), List.of(), new CreateContentArticleCommand.GalleryCommand(null, List.of())
        );
    }

    private static ContentArticleWriteModel model(String title) {
        return new ContentArticleWriteModel(
                ArticleType.GALLERY, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC, null, title, null, "", List.of(),
                null, ContentRating.GENERAL, PUBLISHED_AT, List.of(), List.of(),
                new ContentArticleWriteModel.GalleryWriteModel(GalleryLayout.MASONRY, List.of())
        );
    }
}
