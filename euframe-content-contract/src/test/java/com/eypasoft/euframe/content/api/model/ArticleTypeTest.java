package com.eypasoft.euframe.content.api.model;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** {@link ArticleType} 单元测试。 */
class ArticleTypeTest {

    @Test
    void parseOptionalFilterReturnsNullForNullAndBlank() {
        assertNull(ArticleType.parseOptionalFilter(null));
        assertNull(ArticleType.parseOptionalFilter(""));
        assertNull(ArticleType.parseOptionalFilter("   \t\n "));
    }

    @Test
    void parseOptionalFilterReturnsNullForAllCaseInsensitively() {
        assertNull(ArticleType.parseOptionalFilter("all"));
        assertNull(ArticleType.parseOptionalFilter("ALL"));
        assertNull(ArticleType.parseOptionalFilter("  All \t"));
    }

    @Test
    void parseOptionalFilterTrimsAndMatchesValidTypesCaseInsensitively() {
        assertEquals(ArticleType.VIDEO, ArticleType.parseOptionalFilter("VIDEO"));
        assertEquals(ArticleType.MUSIC, ArticleType.parseOptionalFilter("music"));
        assertEquals(ArticleType.LITERATURE, ArticleType.parseOptionalFilter("  LiTeRaTuRe \t"));
        assertEquals(ArticleType.GALLERY, ArticleType.parseOptionalFilter("gallery"));
        assertEquals(ArticleType.GAME, ArticleType.parseOptionalFilter(" Game "));
    }

    @Test
    void parseOptionalFilterThrows400BusinessExceptionOnInvalidValues() {
        for (String raw : new String[] {"unknown", "article", "all_types"}) {
            BusinessException exception = assertThrows(BusinessException.class,
                    () -> ArticleType.parseOptionalFilter(raw));
            assertEquals(400, exception.getStatus());
            assertEquals("不支持的内容类型", exception.getMessage());
        }
    }
}
