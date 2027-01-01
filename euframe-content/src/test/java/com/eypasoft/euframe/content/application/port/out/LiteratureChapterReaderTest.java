package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.application.query.LiteratureChapterView;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LiteratureChapterReaderTest {

    @Test
    void findBodyMapReturnsEmptyMapWithoutCallingFindBodiesWhenChapterIdsNullOrEmpty() {
        AtomicBoolean called = new AtomicBoolean(false);
        LiteratureChapterReader reader = new StubReader((articleId, chapterIds) -> {
            called.set(true);
            return List.of();
        });

        assertEquals(Map.of(), reader.findBodyMap(10L, null));
        assertEquals(Map.of(), reader.findBodyMap(10L, List.of()));
        assertFalse(called.get());
    }

    @Test
    void findBodyMapMapsReturnedChapterBodiesByParsedLongId() {
        LiteratureChapterReader reader = new StubReader((articleId, chapterIds) -> List.of(
                new LiteratureChapterView.ChapterBody("101", "第一章", "<p>正文一</p>", 3),
                new LiteratureChapterView.ChapterBody("102", "第二章", "<p>正文二</p>", 3)
        ));

        Map<Long, String> result = reader.findBodyMap(10L, List.of(101L, 102L));

        assertEquals(Map.of(101L, "<p>正文一</p>", 102L, "<p>正文二</p>"), result);
    }

    @Test
    void findBodyMapReturnsEmptyMapWhenFindBodiesReturnsNullOrEmpty() {
        LiteratureChapterReader emptyReader = new StubReader((articleId, chapterIds) -> List.of());
        LiteratureChapterReader nullReader = new StubReader((articleId, chapterIds) -> null);

        assertTrue(emptyReader.findBodyMap(10L, List.of(101L)).isEmpty());
        assertTrue(nullReader.findBodyMap(10L, List.of(101L)).isEmpty());
    }

    @FunctionalInterface
    private interface BodiesFinder {
        List<LiteratureChapterView.ChapterBody> find(long articleId, Collection<Long> chapterIds);
    }

    private record StubReader(BodiesFinder finder) implements LiteratureChapterReader {
        @Override
        public Optional<ReadableChapterRow> findReadable(long articleId, long chapterId) {
            return Optional.empty();
        }

        @Override
        public Optional<ChapterBodyRow> findBody(long articleId, long chapterId) {
            return Optional.empty();
        }

        @Override
        public List<LiteratureChapterView.ChapterBody> findBodies(long articleId, Collection<Long> chapterIds) {
            return finder.find(articleId, chapterIds);
        }
    }
}
