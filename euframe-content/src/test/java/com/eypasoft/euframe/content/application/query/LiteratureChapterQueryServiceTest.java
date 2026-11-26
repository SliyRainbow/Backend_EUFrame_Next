package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;

import com.eypasoft.euframe.content.adapter.out.sanitization.JsoupContentBodyPolicy;
import com.eypasoft.euframe.content.application.port.in.ReadLiteratureChapterUseCase;
import com.eypasoft.euframe.content.application.port.out.LiteratureChapterReader;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class LiteratureChapterQueryServiceTest {

    private static final long WORK = 70L;
    private static final long CHAPTER = 700L;
    private static final long AUTHOR = 9L;

    private final LiteratureChapterReader reader = mock(LiteratureChapterReader.class);
    private final LiteratureChapterQueryService service = new LiteratureChapterQueryService(reader,
                new ContentBodyAccessService(new JsoupContentBodyPolicy(),
                        (article, user) -> false, user -> java.util.Optional.empty()),
                ContentPolicyTestFixture.allowingReads());

    @Test
    void readersWithinTheRatingSeeTheChapterOthersOnlyLearnItIsRestricted() {
        chapter(ContentRating.MATURE);

        assertInstanceOf(ReadLiteratureChapterUseCase.Readable.class, service.read(WORK, CHAPTER, 10L, ContentRating.MATURE));
        assertInstanceOf(ReadLiteratureChapterUseCase.RatingRestricted.class, service.read(WORK, CHAPTER, 10L, ContentRating.TEEN));
        // 游客、上限缺失都按最严处理
        assertInstanceOf(ReadLiteratureChapterUseCase.RatingRestricted.class, service.read(WORK, CHAPTER, null, null));
    }

    @Test
    void theAuthorReadsTheirOwnChapterRegardlessOfRating() {
        chapter(ContentRating.ADULT);

        assertInstanceOf(ReadLiteratureChapterUseCase.Readable.class, service.read(WORK, CHAPTER, AUTHOR, ContentRating.GENERAL));
    }

    @Test
    void unknownOrInvisibleChaptersAreNotFound() {
        when(reader.findReadable(WORK, CHAPTER)).thenReturn(Optional.empty());

        assertInstanceOf(ReadLiteratureChapterUseCase.NotFound.class, service.read(WORK, CHAPTER, AUTHOR, ContentRating.ADULT));
    }

    @Test
    void invalidIdsNeverReachTheDatabase() {
        LiteratureChapterReader untouched = mock(LiteratureChapterReader.class);
        LiteratureChapterQueryService guarded = new LiteratureChapterQueryService(untouched,
                new ContentBodyAccessService(new JsoupContentBodyPolicy(),
                        (article, user) -> false, user -> java.util.Optional.empty()),
                ContentPolicyTestFixture.allowingReads());

        assertInstanceOf(ReadLiteratureChapterUseCase.NotFound.class, guarded.read(0, CHAPTER, null, ContentRating.ADULT));
        assertInstanceOf(ReadLiteratureChapterUseCase.NotFound.class, guarded.read(WORK, -1, null, ContentRating.ADULT));
        verifyNoInteractions(untouched);
    }

    /** 编辑器按章加载正文：只给作品的作者，别人（哪怕知道 id）什么也拿不到 */
    @Test
    void onlyTheAuthorLoadsAChapterForEditing() {
        when(reader.findBody(WORK, CHAPTER)).thenReturn(Optional.of(new LiteratureChapterReader.ChapterBodyRow(
                new LiteratureChapterView.ChapterBody("700", "第一章", "<p>草稿</p>", 2), AUTHOR)));

        assertEquals("<p>草稿</p>", service.editable(WORK, CHAPTER, AUTHOR).orElseThrow().bodyHtml());
        assertTrue(service.editable(WORK, CHAPTER, 10L).isEmpty());
    }

    private void chapter(ContentRating rating) {
        Instant now = Instant.parse("2026-09-27T00:00:00Z");
        when(reader.findReadable(WORK, CHAPTER)).thenReturn(Optional.of(new LiteratureChapterReader.ReadableChapterRow(
                new LiteratureChapterView.ReadableChapter("700", "70", 0, "第一章", "<p>正文</p>", 2, now, now, null, "701"),
                AUTHOR, rating
        )));
    }
}
