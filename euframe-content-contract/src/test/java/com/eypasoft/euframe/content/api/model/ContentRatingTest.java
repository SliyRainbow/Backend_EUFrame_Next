package com.eypasoft.euframe.content.api.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** {@link ContentRating} 单元测试。 */
class ContentRatingTest {

    @Test
    void orDefaultReturnsGeneralWhenNull() {
        assertEquals(ContentRating.GENERAL, ContentRating.orDefault(null));
    }

    @Test
    void orDefaultReturnsNonNullRatingUnchanged() {
        assertEquals(ContentRating.GENERAL, ContentRating.orDefault(ContentRating.GENERAL));
        assertEquals(ContentRating.TEEN, ContentRating.orDefault(ContentRating.TEEN));
        assertEquals(ContentRating.ADULT, ContentRating.orDefault(ContentRating.ADULT));
    }
}
