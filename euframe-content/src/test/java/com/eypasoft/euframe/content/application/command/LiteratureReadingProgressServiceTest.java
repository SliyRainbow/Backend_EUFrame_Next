package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.exception.FailureReason;
import com.eypasoft.euframe.content.ContentPolicyTestFixture;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.application.port.out.LiteratureChapterReader;
import com.eypasoft.euframe.content.application.port.out.LiteratureReadingProgressStore;
import com.eypasoft.euframe.content.application.port.out.LiteratureReadingProgressStore.StoredProgress;
import com.eypasoft.euframe.content.application.query.ContentAccessPolicy;
import com.eypasoft.euframe.content.application.query.LiteratureChapterView;
import com.eypasoft.euframe.content.application.query.LiteratureReadingProgressView;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class LiteratureReadingProgressServiceTest {

    private static final long WORK = 70L;
    private static final long CHAPTER_1 = 700L;
    private static final long CHAPTER_2 = 701L;
    private static final long AUTHOR = 9L;
    private static final long READER = 10L;
    private static final Instant FIXED_NOW = Instant.parse("2026-09-27T12:00:00Z");

    private final LiteratureReadingProgressStore store = mock(LiteratureReadingProgressStore.class);
    private final LiteratureChapterReader chapters = mock(LiteratureChapterReader.class);
    private final Clock clock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
    private final LiteratureReadingProgressService service = new LiteratureReadingProgressService(
            store, chapters, ContentPolicyTestFixture.allowingReads(), clock);

    @Test
    void upsertsAndRetrievesValidProgress() {
        readableChapter(CHAPTER_1, ContentRating.GENERAL);
        when(store.upsertLastWriteWins(READER, WORK, CHAPTER_1, 0.42, FIXED_NOW))
                .thenReturn(new StoredProgress(READER, WORK, CHAPTER_1, 0.42, FIXED_NOW));
        when(store.find(READER, WORK))
                .thenReturn(Optional.of(new StoredProgress(READER, WORK, CHAPTER_1, 0.42, FIXED_NOW)));

        LiteratureReadingProgressView saved = service.upsert(WORK, READER, ContentRating.GENERAL, CHAPTER_1, 0.42, null);
        assertEquals("70", saved.articleId());
        assertEquals("700", saved.chapterId());
        assertEquals(0.42, saved.scrollRatio());
        assertEquals(FIXED_NOW, saved.updatedAt());

        LiteratureReadingProgressView loaded = service.find(WORK, READER, ContentRating.GENERAL).orElseThrow();
        assertEquals(saved, loaded);
    }

    @Test
    void clampsScrollRatioToUnitInterval() {
        readableChapter(CHAPTER_1, ContentRating.GENERAL);
        when(store.upsertLastWriteWins(anyLong(), anyLong(), anyLong(), anyDouble(), any()))
                .thenAnswer(inv -> new StoredProgress(
                        inv.getArgument(0), inv.getArgument(1), inv.getArgument(2), inv.getArgument(3), inv.getArgument(4)));

        assertEquals(0.0, service.upsert(WORK, READER, ContentRating.GENERAL, CHAPTER_1, -0.5, FIXED_NOW).scrollRatio());
        assertEquals(0.0, service.upsert(WORK, READER, ContentRating.GENERAL, CHAPTER_1, -0.0, FIXED_NOW).scrollRatio());
        assertEquals(0.0, service.upsert(WORK, READER, ContentRating.GENERAL, CHAPTER_1, null, FIXED_NOW).scrollRatio());
        assertEquals(0.0, service.upsert(WORK, READER, ContentRating.GENERAL, CHAPTER_1, Double.NaN, FIXED_NOW).scrollRatio());
        assertEquals(0.0, service.upsert(WORK, READER, ContentRating.GENERAL, CHAPTER_1, Double.POSITIVE_INFINITY, FIXED_NOW).scrollRatio());
        assertEquals(1.0, service.upsert(WORK, READER, ContentRating.GENERAL, CHAPTER_1, 1.85, FIXED_NOW).scrollRatio());
        assertEquals(0.75, service.upsert(WORK, READER, ContentRating.GENERAL, CHAPTER_1, 0.75, FIXED_NOW).scrollRatio());
    }

    @Test
    void rejectsChaptersNotBelongingToTheArticleOrInvalidIds() {
        when(chapters.findReadable(WORK, 999L)).thenReturn(Optional.empty());

        assertEquals(404, assertThrows(BusinessException.class,
                () -> service.upsert(WORK, READER, ContentRating.GENERAL, 999L, 0.2, FIXED_NOW)).getStatus());
        assertEquals(404, assertThrows(BusinessException.class,
                () -> service.upsert(0L, READER, ContentRating.GENERAL, CHAPTER_1, 0.2, FIXED_NOW)).getStatus());
        assertEquals(404, assertThrows(BusinessException.class,
                () -> service.upsert(WORK, READER, ContentRating.GENERAL, -1L, 0.2, FIXED_NOW)).getStatus());
        verifyNoInteractions(store);
    }

    @Test
    void enforcesContentRatingOnUpsertWhileAllowingTheAuthor() {
        readableChapter(CHAPTER_1, ContentRating.ADULT);
        when(store.upsertLastWriteWins(AUTHOR, WORK, CHAPTER_1, 0.5, FIXED_NOW))
                .thenReturn(new StoredProgress(AUTHOR, WORK, CHAPTER_1, 0.5, FIXED_NOW));

        BusinessException restricted = assertThrows(BusinessException.class,
                () -> service.upsert(WORK, READER, ContentRating.TEEN, CHAPTER_1, 0.5, FIXED_NOW));
        assertEquals(FailureReason.RATING_RESTRICTED, restricted.getReason());

        // Missing rating defaults to strictest (GENERAL)
        BusinessException missingRating = assertThrows(BusinessException.class,
                () -> service.upsert(WORK, READER, null, CHAPTER_1, 0.5, FIXED_NOW));
        assertEquals(FailureReason.RATING_RESTRICTED, missingRating.getReason());

        // Author can save progress on their own adult work regardless of viewer rating
        LiteratureReadingProgressView authorSaved = service.upsert(WORK, AUTHOR, ContentRating.GENERAL, CHAPTER_1, 0.5, FIXED_NOW);
        assertEquals("700", authorSaved.chapterId());
    }

    @Test
    void enforcesVisibilityPolicyOnUpsertAndFallsBackCleanlyOnFind() {
        ContentAccessPolicy denying = mock(ContentAccessPolicy.class);
        when(denying.canRead(WORK, READER)).thenReturn(false);
        doThrow(new BusinessException(404, "内容不存在或不可访问")).when(denying).requireReadable(WORK, READER);
        LiteratureReadingProgressService guarded = new LiteratureReadingProgressService(store, chapters, denying, clock);

        assertTrue(guarded.find(WORK, READER, ContentRating.ADULT).isEmpty());
        assertEquals(404, assertThrows(BusinessException.class,
                () -> guarded.upsert(WORK, READER, ContentRating.ADULT, CHAPTER_1, 0.2, FIXED_NOW)).getStatus());
        verifyNoInteractions(store);
    }

    @Test
    void findFallsBackCleanlyWhenSavedChapterWasDeletedOrRatingRestricted() {
        when(store.find(READER, WORK)).thenReturn(Optional.of(new StoredProgress(READER, WORK, CHAPTER_1, 0.6, FIXED_NOW)));

        // Deleted / unpublished chapter
        when(chapters.findReadable(WORK, CHAPTER_1)).thenReturn(Optional.empty());
        assertTrue(service.find(WORK, READER, ContentRating.ADULT).isEmpty());

        // Chapter rating now exceeds reader's rating
        readableChapter(CHAPTER_1, ContentRating.ADULT);
        assertTrue(service.find(WORK, READER, ContentRating.GENERAL).isEmpty());

        // Author still sees their own progress
        when(store.find(AUTHOR, WORK)).thenReturn(Optional.of(new StoredProgress(AUTHOR, WORK, CHAPTER_1, 0.6, FIXED_NOW)));
        assertTrue(service.find(WORK, AUTHOR, ContentRating.GENERAL).isPresent());
    }

    @Test
    void forwardsClientUpdatedAtForLastWriteWinsMergeAndReturnsWinningState() {
        readableChapter(CHAPTER_1, ContentRating.GENERAL);
        Instant olderClientTs = Instant.parse("2026-09-27T10:00:00Z");
        Instant newerServerTs = Instant.parse("2026-09-27T11:00:00Z");
        when(store.upsertLastWriteWins(READER, WORK, CHAPTER_1, 0.2, olderClientTs))
                .thenReturn(new StoredProgress(READER, WORK, CHAPTER_2, 0.8, newerServerTs));

        LiteratureReadingProgressView result = service.upsert(WORK, READER, ContentRating.GENERAL, CHAPTER_1, 0.2, olderClientTs);

        verify(store).upsertLastWriteWins(READER, WORK, CHAPTER_1, 0.2, olderClientTs);
        assertEquals("701", result.chapterId());
        assertEquals(0.8, result.scrollRatio());
        assertEquals(newerServerTs, result.updatedAt());
    }

    private void readableChapter(long chapterId, ContentRating rating) {
        when(chapters.findReadable(WORK, chapterId)).thenReturn(Optional.of(new LiteratureChapterReader.ReadableChapterRow(
                new LiteratureChapterView.ReadableChapter(
                        Long.toString(chapterId), Long.toString(WORK), 0, "第一章", "<p>正文</p>", 2, FIXED_NOW, FIXED_NOW, null, null),
                AUTHOR, rating
        )));
    }
}
