package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.application.port.in.BatchManageCreatorWorksUseCase;
import com.eypasoft.euframe.content.application.port.in.BatchManageCreatorWorksUseCase.WorkTarget;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.port.out.UpdateContentArticlePort;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CreatorWorkBatchServiceTest {

    private final UpdateContentArticlePort articles = mock(UpdateContentArticlePort.class);
    private final ArticleRevisionPort revisions = mock(ArticleRevisionPort.class);
    private final DeleteContentArticleService deleteService = new DeleteContentArticleService(articles, revisions);
    private final TransitionContentArticleStatusService statusService = new TransitionContentArticleStatusService(articles);
    private final CreatorWorkBatchService batchService = new CreatorWorkBatchService(deleteService, statusService);

    @Test
    void batchDeleteEnforcesMaxSizeAndIsolatesPartialFailures() {
        List<WorkTarget> tooMany = IntStream.rangeClosed(1, BatchManageCreatorWorksUseCase.MAX_BATCH_SIZE + 1)
                .mapToObj(i -> new WorkTarget(i, 0L))
                .toList();
        assertEquals(400, assertThrows(BusinessException.class, () -> batchService.batchDelete(9L, tooMany)).getStatus());

        when(articles.findState(1L)).thenReturn(Optional.of(state(1L, 9L, ArticleStatus.PUBLISHED, 2L)));
        when(articles.softDelete(1L, 9L, 2L)).thenReturn(true);
        when(articles.findState(2L)).thenReturn(Optional.of(state(2L, 99L, ArticleStatus.DRAFT, 1L)));
        when(articles.findState(3L)).thenReturn(Optional.of(state(3L, 9L, ArticleStatus.DRAFT, 5L)));
        when(articles.softDelete(3L, 9L, 4L)).thenReturn(false);
        when(articles.findState(4L)).thenReturn(Optional.empty());

        var result = batchService.batchDelete(9L, List.of(
                new WorkTarget(1L, 2L),
                new WorkTarget(1L, 2L),
                new WorkTarget(2L, 1L),
                new WorkTarget(3L, 4L),
                new WorkTarget(4L, 0L)
        ));

        assertEquals(List.of("1"), result.succeeded());
        assertEquals(4, result.failed().size());
        assertEquals(400, result.failed().get(0).status());
        assertEquals(403, result.failed().get(1).status());
        assertEquals(409, result.failed().get(2).status());
        assertEquals(404, result.failed().get(3).status());
        verify(revisions).delete(1L);
        verify(revisions, never()).delete(2L);
        verify(revisions, never()).delete(3L);
    }

    @Test
    void batchUpdateStatusValidatesTargetAndTransitionsWithPartialFailureIsolation() {
        assertEquals(400, assertThrows(BusinessException.class,
                () -> batchService.batchUpdateStatus(9L, ArticleStatus.PUBLISHED, List.of(new WorkTarget(1L, 1L)))).getStatus());
        assertEquals(400, assertThrows(BusinessException.class,
                () -> batchService.batchUpdateStatus(9L, ArticleStatus.IN_REVIEW, List.of(new WorkTarget(1L, 1L)))).getStatus());
        assertEquals(400, assertThrows(BusinessException.class,
                () -> batchService.batchUpdateStatus(9L, ArticleStatus.REJECTED, List.of(new WorkTarget(1L, 1L)))).getStatus());

        when(articles.findState(10L)).thenReturn(Optional.of(state(10L, 9L, ArticleStatus.PUBLISHED, 1L)));
        when(articles.updateStatus(10L, 9L, 1L, ArticleStatus.ARCHIVED)).thenReturn(true);
        when(articles.findState(11L)).thenReturn(Optional.of(state(11L, 9L, ArticleStatus.IN_REVIEW, 1L)));
        when(articles.findState(12L)).thenReturn(Optional.of(state(12L, 9L, ArticleStatus.ARCHIVED, 1L)));
        when(articles.findState(13L)).thenReturn(Optional.of(state(13L, 9L, ArticleStatus.DRAFT, 3L)));
        when(articles.updateStatus(13L, 9L, 2L, ArticleStatus.ARCHIVED)).thenReturn(false);

        var archiveResult = batchService.batchUpdateStatus(9L, ArticleStatus.ARCHIVED, List.of(
                new WorkTarget(10L, 1L),
                new WorkTarget(11L, 1L),
                new WorkTarget(12L, 1L),
                new WorkTarget(13L, 2L)
        ));

        assertEquals(List.of("10"), archiveResult.succeeded());
        assertEquals(3, archiveResult.failed().size());
        assertEquals("11", archiveResult.failed().get(0).id());
        assertEquals(409, archiveResult.failed().get(0).status());
        assertEquals("12", archiveResult.failed().get(1).id());
        assertEquals(409, archiveResult.failed().get(1).status());
        assertEquals("13", archiveResult.failed().get(2).id());
        assertEquals(409, archiveResult.failed().get(2).status());
        verify(articles, never()).updateStatus(eq(11L), anyLong(), anyLong(), any());

        when(articles.findState(20L)).thenReturn(Optional.of(state(20L, 9L, ArticleStatus.ARCHIVED, 2L)));
        when(articles.updateStatus(20L, 9L, 2L, ArticleStatus.DRAFT)).thenReturn(true);
        when(articles.findState(21L)).thenReturn(Optional.of(state(21L, 9L, ArticleStatus.PUBLISHED, 2L)));

        var draftResult = batchService.batchUpdateStatus(9L, ArticleStatus.DRAFT, List.of(
                new WorkTarget(20L, 2L),
                new WorkTarget(21L, 2L)
        ));
        assertEquals(List.of("20"), draftResult.succeeded());
        assertEquals(1, draftResult.failed().size());
        assertEquals("21", draftResult.failed().getFirst().id());
        assertEquals(409, draftResult.failed().getFirst().status());
    }

    private static long eq(long value) {
        return org.mockito.ArgumentMatchers.eq(value);
    }

    private static UpdateContentArticlePort.ArticleEditState state(long id, long authorId, ArticleStatus status, long version) {
        return new UpdateContentArticlePort.ArticleEditState(
                id, authorId, ArticleType.VIDEO, status, null, version, Set.of(), false);
    }
}
