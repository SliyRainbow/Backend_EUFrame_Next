package com.eypasoft.euframe.commerce.common;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CommerceDocumentNumbersTest {

    @Test
    void nextFormatsPrefixUtcTimestampAndEightCharSuffix() {
        Instant now = Instant.parse("2026-04-05T06:07:08.999Z");

        String refundNo = CommerceDocumentNumbers.next("RF", now);
        assertThat(refundNo)
                .hasSize(24)
                .startsWith("RF20260405060708")
                .matches("^RF20260405060708[0-9a-f]{8}$");

        String withdrawalNo = CommerceDocumentNumbers.next("WD", now);
        assertThat(withdrawalNo)
                .hasSize(24)
                .startsWith("WD20260405060708")
                .matches("^WD20260405060708[0-9a-f]{8}$");
    }

    @Test
    void nextUsesUtcTimestampRegardlessOfSourceOffset() {
        Instant now = OffsetDateTime.of(2026, 4, 6, 1, 2, 3, 0, ZoneOffset.ofHours(8)).toInstant();

        String number = CommerceDocumentNumbers.next("WD", now);
        assertThat(number)
                .hasSize(24)
                .startsWith("WD20260405170203");
    }

    @Test
    void nextRejectsNullPrefix() {
        Instant now = Instant.parse("2026-04-05T06:07:08Z");

        assertThatThrownBy(() -> CommerceDocumentNumbers.next(null, now))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("prefix");
    }

    @Test
    void nextRejectsNullInstant() {
        assertThatThrownBy(() -> CommerceDocumentNumbers.next("RF", null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("now");
    }

    @Test
    void nextGeneratesUniqueNumbersForSameInstant() {
        Instant now = Instant.parse("2026-04-05T06:07:08Z");
        int count = 100;
        Set<String> generated = new HashSet<>(count);

        for (int i = 0; i < count; i++) {
            generated.add(CommerceDocumentNumbers.next("RF", now));
        }

        assertThat(generated).hasSize(count);
    }
}
