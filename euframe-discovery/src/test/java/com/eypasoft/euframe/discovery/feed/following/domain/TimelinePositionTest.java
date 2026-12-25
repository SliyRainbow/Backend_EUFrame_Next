package com.eypasoft.euframe.discovery.feed.following.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.TimelineBound;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TimelinePositionTest {
    private static final Instant NOON = Instant.parse("2026-09-24T12:00:00.123456Z");

    @Test
    void newerFirstThenContentBeforeTopicsAtTheSameInstantThenHigherIdFirst() {
        var older = new TimelinePosition(NOON.minusSeconds(1), TimelineSource.CONTENT, 99);
        var contentHigh = new TimelinePosition(NOON, TimelineSource.CONTENT, 9);
        var contentLow = new TimelinePosition(NOON, TimelineSource.CONTENT, 3);
        var topic = new TimelinePosition(NOON, TimelineSource.FORUM_TOPIC, 50);
        List<TimelinePosition> shuffled = new ArrayList<>(List.of(older, topic, contentLow, contentHigh));
        Collections.shuffle(shuffled);

        Collections.sort(shuffled);

        assertThat(shuffled).containsExactly(contentHigh, contentLow, topic, older);
    }

    @Test
    void boundForTheSameSourceContinuesAfterTheExactRow() {
        var position = new TimelinePosition(NOON, TimelineSource.FORUM_TOPIC, 42);

        assertThat(position.boundFor(TimelineSource.FORUM_TOPIC)).isEqualTo(TimelineBound.after(NOON, 42));
    }

    @Test
    void boundForOtherSourcesDependsOnWhichSideOfTheTieTheyRank() {
        // 作品排在同一时刻的帖子前面：停在帖子上，同一时刻的作品已经全部出过
        var onTopic = new TimelinePosition(NOON, TimelineSource.FORUM_TOPIC, 42);
        assertThat(onTopic.boundFor(TimelineSource.CONTENT)).isEqualTo(TimelineBound.before(NOON));

        // 停在作品上，同一时刻的帖子一条都还没出
        var onContent = new TimelinePosition(NOON, TimelineSource.CONTENT, 7);
        assertThat(onContent.boundFor(TimelineSource.FORUM_TOPIC)).isEqualTo(TimelineBound.atOrBefore(NOON));
    }

    @Test
    void cursorRoundTripKeepsMicrosecondPrecision() {
        var position = new TimelinePosition(NOON, TimelineSource.FORUM_TOPIC, 42);

        assertThat(TimelinePosition.fromCursor(position.toCursor())).isEqualTo(position);
    }

    @Test
    void rejectsMalformedOrForgedCursorsAsBadRequests() {
        for (String cursor : List.of("", "not-base64!", encode("v1|1|CONTENT"), encode("v2|1|CONTENT|1"),
                encode("v1|x|CONTENT|1"), encode("v1|1|COMMENT|1"), encode("v1|1|CONTENT|0"))) {
            assertThatThrownBy(() -> TimelinePosition.fromCursor(cursor))
                    .as(cursor)
                    .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(400));
        }
    }

    private static String encode(String payload) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }
}
