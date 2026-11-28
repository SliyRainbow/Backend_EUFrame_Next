package com.eypasoft.euframe.recommendation.engine.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 推荐游标只认自己写出去的格式：伪造、截断、换版本一律 400，不猜。 */
class SessionPositionTest {

    @Test
    void roundTrips() {
        SessionPosition position = new SessionPosition(123_456_789L, 40);

        assertThat(SessionPosition.fromCursor(position.toCursor())).isEqualTo(position);
    }

    @Test
    void malformedCursorsAreRejected() {
        for (String cursor : new String[]{"%%%", encode("r1|abc|0"), encode("r1|5|-1"), encode("r1|0|10"),
                encode("r2|5|10"), encode("r1|5"), encode("r1|5|0"), encode("r2|5|0|all|"), encode("h1|1758780000000000|1")}) {
            assertThatThrownBy(() -> SessionPosition.fromCursor(cursor)).isInstanceOf(BusinessException.class);
        }
    }

    private static String encode(String payload) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }
}
