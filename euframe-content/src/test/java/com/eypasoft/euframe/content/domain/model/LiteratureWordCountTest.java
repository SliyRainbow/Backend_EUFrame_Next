package com.eypasoft.euframe.content.domain.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LiteratureWordCountTest {

    @Test
    void countsEveryNonWhitespaceCharacter() {
        assertEquals(6, LiteratureWordCount.of("友谊就是魔法"));
        assertEquals(10, LiteratureWordCount.of("Hello world"));
        assertEquals(8, LiteratureWordCount.of("“暮光”说：好！"));
    }

    @Test
    void ignoresEveryKindOfSpaceIncludingFullWidthAndNonBreaking() {
        assertEquals(4, LiteratureWordCount.of("  第一\n\t章　 一 "));
    }

    @Test
    void countsCodePointsSoAnEmojiIsOneCharacter() {
        assertEquals(3, LiteratureWordCount.of("小马🦄"));
    }

    @Test
    void emptyTextHasNoWords() {
        assertEquals(0, LiteratureWordCount.of(null));
        assertEquals(0, LiteratureWordCount.of(""));
        assertEquals(0, LiteratureWordCount.of(" \n "));
    }
}
