package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.port.out.UpdateContentArticlePort;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DeleteContentArticleServiceTest {

    private final UpdateContentArticlePort articles = mock(UpdateContentArticlePort.class);
    private final ArticleRevisionPort revisions = mock(ArticleRevisionPort.class);
    private final DeleteContentArticleService service = new DeleteContentArticleService(articles, revisions);

    @Test
    void theAuthorDeletesTheirWorkInAnyStateAndItsRevisionGoesWithIt() {
        state(ArticleStatus.PUBLISHED);
        when(articles.softDelete(7, 9, 3)).thenReturn(true);

        service.delete(7, 9, 3);

        verify(revisions).delete(7);
    }

    @Test
    void othersCannotDeleteItAndAStaleVersionIsAConflict() {
        state(ArticleStatus.DRAFT);

        assertEquals(403, assertThrows(BusinessException.class, () -> service.delete(7, 10, 3)).getStatus());
        assertEquals(409, assertThrows(BusinessException.class, () -> service.delete(7, 9, 2)).getStatus());
        verify(articles, never()).softDelete(anyLong(), eq(10L), anyLong());
        verifyNoInteractions(revisions);
    }

    private void state(ArticleStatus status) {
        when(articles.findState(7)).thenReturn(Optional.of(new UpdateContentArticlePort.ArticleEditState(
                7, 9, ArticleType.GALLERY, status, null, 3, Set.of(), false)));
    }
}
