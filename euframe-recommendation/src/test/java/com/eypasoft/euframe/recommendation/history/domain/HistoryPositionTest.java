package com.eypasoft.euframe.recommendation.history.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HistoryPositionTest {

    @Test
    void keepsMicrosecondPrecisionAcrossTheCursor() {
        HistoryPosition position = new HistoryPosition(Instant.parse("2026-09-25T06:00:00.123456Z"), 42);

        assertThat(HistoryPosition.fromCursor(position.toCursor())).isEqualTo(position);
    }

    @Test
    void malformedCursorsAreRejected() {
        for (String cursor : new String[]{"%%%", encode("h1|x|1"), encode("h1|0|0"), encode("h2|0|1"), encode("r1|5|0")}) {
            assertThatThrownBy(() -> HistoryPosition.fromCursor(cursor)).isInstanceOf(BusinessException.class);
        }
    }

    private static String encode(String payload) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }
}
