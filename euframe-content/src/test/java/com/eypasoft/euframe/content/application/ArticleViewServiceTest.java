package com.eypasoft.euframe.content.application;

import com.eypasoft.euframe.content.application.port.out.ArticleViewPersistencePort;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class ArticleViewServiceTest {

    private final ArticleViewPersistencePort views = mock(ArticleViewPersistencePort.class);
    private final ArticleViewService service = new ArticleViewService(views);

    @Test
    void recordsValidViewWithTodaysDate() {
        service.recordView(7L, "u42");

        verify(views).recordViewIfNew(eq(7L), eq("u42"), eq(LocalDate.now()));
    }

    @Test
    void skipsBlankViewKeyAndInvalidArticleId() {
        service.recordView(7L, null);
        service.recordView(7L, " ");
        service.recordView(0L, "u42");

        verify(views, never()).recordViewIfNew(anyLong(), any(), any());
    }

    @Test
    void purgeKeepsMarksOfTodayAndYesterday() {
        service.purgeStaleViewMarks();

        verify(views).purgeViewMarksBefore(eq(LocalDate.now().minusDays(1)));
    }
}
