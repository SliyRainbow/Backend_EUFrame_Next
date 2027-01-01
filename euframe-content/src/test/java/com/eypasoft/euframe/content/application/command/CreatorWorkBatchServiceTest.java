package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.application.port.in.BatchManageCreatorWorksUseCase;
import com.eypasoft.euframe.content.application.port.in.BatchManageCreatorWorksUseCase.WorkTarget;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.port.out.UpdateContentArticlePort;
import com.eypasoft.euframe.content.application.port.out.UpdateContentArticlePort.BatchArticleState;
import com.eypasoft.euframe.content.application.port.out.UpdateContentArticlePort.VersionedArticle;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CreatorWorkBatchServiceTest {

    private final UpdateContentArticlePort articles = mock(UpdateContentArticlePort.class);
    private final ArticleRevisionPort revisions = mock(ArticleRevisionPort.class);
    private final CreatorWorkBatchService batchService = new CreatorWorkBatchService(articles, revisions);

    @Test
    void batchDeleteEnforcesMaxSizeAndIsolatesPartialFailures() {
        List<WorkTarget> tooMany = IntStream.rangeClosed(1, BatchManageCreatorWorksUseCase.MAX_BATCH_SIZE + 1)
                .mapToObj(i -> new WorkTarget(i, 0L))
                .toList();
        assertEquals(400, assertThrows(BusinessException.class, () -> batchService.batchDelete(9L, tooMany)).getStatus());

        when(articles.findBatchStates(List.of(1L, 2L, 3L, 4L))).thenReturn(Map.of(
                1L, state(1L, 9L, ArticleStatus.PUBLISHED, 2L),
                2L, state(2L, 99L, ArticleStatus.DRAFT, 1L),
                3L, state(3L, 9L, ArticleStatus.DRAFT, 5L)
        ));
        when(articles.batchSoftDelete(9L, List.of(new VersionedArticle(1L, 2L)))).thenReturn(Set.of(1L));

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
        verify(revisions).deleteBatch(Set.of(1L));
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

        when(articles.findBatchStates(List.of(10L, 11L, 12L, 13L))).thenReturn(Map.of(
                10L, state(10L, 9L, ArticleStatus.PUBLISHED, 1L),
                11L, state(11L, 9L, ArticleStatus.IN_REVIEW, 1L),
                12L, state(12L, 9L, ArticleStatus.ARCHIVED, 1L),
                13L, state(13L, 9L, ArticleStatus.DRAFT, 3L)
        ));
        when(articles.batchUpdateStatus(9L, ArticleStatus.ARCHIVED, List.of(new VersionedArticle(10L, 1L))))
                .thenReturn(Set.of(10L));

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
        verify(articles).batchUpdateStatus(9L, ArticleStatus.ARCHIVED, List.of(new VersionedArticle(10L, 1L)));

        when(articles.findBatchStates(List.of(20L, 21L))).thenReturn(Map.of(
                20L, state(20L, 9L, ArticleStatus.ARCHIVED, 2L),
                21L, state(21L, 9L, ArticleStatus.PUBLISHED, 2L)
        ));
        when(articles.batchUpdateStatus(9L, ArticleStatus.DRAFT, List.of(new VersionedArticle(20L, 2L))))
                .thenReturn(Set.of(20L));

        var draftResult = batchService.batchUpdateStatus(9L, ArticleStatus.DRAFT, List.of(
                new WorkTarget(20L, 2L),
                new WorkTarget(21L, 2L)
        ));
        assertEquals(List.of("20"), draftResult.succeeded());
        assertEquals(1, draftResult.failed().size());
        assertEquals("21", draftResult.failed().getFirst().id());
        assertEquals(409, draftResult.failed().getFirst().status());
    }

    @Test
    void batchOperationsClassifyConcurrentOptimisticLockConflictsAndPreserveRequestOrder() {
        when(articles.findBatchStates(List.of(30L, 31L))).thenReturn(Map.of(
                30L, state(30L, 9L, ArticleStatus.DRAFT, 1L),
                31L, state(31L, 9L, ArticleStatus.DRAFT, 1L)
        ));
        when(articles.batchSoftDelete(9L, List.of(new VersionedArticle(30L, 1L), new VersionedArticle(31L, 1L))))
                .thenReturn(Set.of(31L));

        var result = batchService.batchDelete(9L, List.of(
                new WorkTarget(30L, 1L),
                new WorkTarget(31L, 1L)
        ));

        assertEquals(List.of("31"), result.succeeded());
        assertEquals(1, result.failed().size());
        assertEquals("30", result.failed().getFirst().id());
        assertEquals(409, result.failed().getFirst().status());
        assertEquals("文章已在别处改过，请刷新后再删除", result.failed().getFirst().reason());
        verify(revisions).deleteBatch(Set.of(31L));
    }

    @Test
    void batchUpdateStatusRejectsNullNonPositiveNegativeVersionAndDuplicateItems() {
        when(articles.findBatchStates(List.of(40L))).thenReturn(Map.of(
                40L, state(40L, 9L, ArticleStatus.PUBLISHED, 1L)
        ));
        when(articles.batchUpdateStatus(9L, ArticleStatus.ARCHIVED, List.of(new VersionedArticle(40L, 1L))))
                .thenReturn(Set.of(40L));

        var result = batchService.batchUpdateStatus(9L, ArticleStatus.ARCHIVED, Arrays.asList(
                null,
                new WorkTarget(0L, 0L),
                new WorkTarget(-5L, 0L),
                new WorkTarget(40L, 1L),
                new WorkTarget(40L, 1L),
                new WorkTarget(41L, -1L)
        ));

        assertEquals(List.of("40"), result.succeeded());
        assertEquals(5, result.failed().size());

        assertEquals("", result.failed().get(0).id());
        assertEquals(400, result.failed().get(0).status());
        assertEquals("文章 ID 无效", result.failed().get(0).reason());

        assertEquals("0", result.failed().get(1).id());
        assertEquals(400, result.failed().get(1).status());
        assertEquals("文章 ID 无效", result.failed().get(1).reason());

        assertEquals("-5", result.failed().get(2).id());
        assertEquals(400, result.failed().get(2).status());
        assertEquals("文章 ID 无效", result.failed().get(2).reason());

        assertEquals("40", result.failed().get(3).id());
        assertEquals(400, result.failed().get(3).status());
        assertEquals("重复的文章 ID", result.failed().get(3).reason());

        assertEquals("41", result.failed().get(4).id());
        assertEquals(400, result.failed().get(4).status());
        assertEquals("expectedVersion 不能为负数", result.failed().get(4).reason());

        verify(articles).findBatchStates(List.of(40L));
        verify(articles).batchUpdateStatus(9L, ArticleStatus.ARCHIVED, List.of(new VersionedArticle(40L, 1L)));
    }

    @Test
    void batchUpdateStatusShortCircuitsWhenAllItemsFailValidation() {
        var result = batchService.batchUpdateStatus(9L, ArticleStatus.ARCHIVED, Arrays.asList(
                null,
                new WorkTarget(0L, 0L),
                new WorkTarget(50L, -2L)
        ));

        assertEquals(List.of(), result.succeeded());
        assertEquals(3, result.failed().size());
        assertEquals(400, result.failed().get(0).status());
        assertEquals(400, result.failed().get(1).status());
        assertEquals(400, result.failed().get(2).status());
        verify(articles, never()).findBatchStates(anyList());
    }

    private static BatchArticleState state(long id, long authorId, ArticleStatus status, long version) {
        return new BatchArticleState(id, authorId, status, version);
    }
}
