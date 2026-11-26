package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ForumTimeCursorTest {
    @Test
    void preservesMicrosecondsAndAcceptsExistingLinks() {
        Instant time = Instant.parse("2026-11-26T00:00:00.123456Z");
        var cursor = ForumTimeCursor.decode(ForumTimeCursor.encode(time, 42));
        assertThat(cursor.at()).isEqualTo(time);
        assertThat(cursor.id()).isEqualTo(42);
        assertThat(ForumTimeCursor.decode(time.toEpochMilli() + "_42").at())
                .isEqualTo(Instant.ofEpochMilli(time.toEpochMilli()));
    }

    @Test
    void rejectsInvalidAnchors() {
        for (String value : new String[]{"t2:invalid_42", "t2:2026-11-26T00:00:00Z_0", "x", "1_x"}) {
            assertThatThrownBy(() -> ForumTimeCursor.decode(value)).isInstanceOf(BusinessException.class);
        }
    }
}
