package com.eypasoft.euframe.common.utils;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link DocumentNumbers} 单元测试。 */
class DocumentNumbersTest {

    @Test
    void nextWithStringPrefixFormatsUtcTimestampAndEightCharLowercaseHexSuffix() {
        Instant now = Instant.parse("2026-04-05T06:07:08.999Z");

        String refundNo = DocumentNumbers.next("RF", now);
        assertEquals(24, refundNo.length());
        assertTrue(refundNo.startsWith("RF20260405060708"));
        assertTrue(refundNo.matches("^RF20260405060708[0-9a-f]{8}$"));

        String emptyPrefixNo = DocumentNumbers.next("", now);
        assertEquals(22, emptyPrefixNo.length());
        assertTrue(emptyPrefixNo.matches("^20260405060708[0-9a-f]{8}$"));
    }

    @Test
    void nextWithCharPrefixFormatsUtcTimestampAndEightCharLowercaseHexSuffix() {
        Instant now = Instant.parse("2026-10-05T08:00:01Z");

        String purchaseNo = DocumentNumbers.next('P', now);
        assertEquals(23, purchaseNo.length());
        assertTrue(purchaseNo.startsWith("P20261005080001"));
        assertTrue(purchaseNo.matches("^P20261005080001[0-9a-f]{8}$"));
    }

    @Test
    void nextUsesUtcTimestampRegardlessOfSourceOffset() {
        Instant now = OffsetDateTime.of(2026, 4, 6, 1, 2, 3, 0, ZoneOffset.ofHours(8)).toInstant();

        String stringPrefixed = DocumentNumbers.next("WD", now);
        assertEquals(24, stringPrefixed.length());
        assertTrue(stringPrefixed.matches("^WD20260405170203[0-9a-f]{8}$"));

        String charPrefixed = DocumentNumbers.next('R', now);
        assertEquals(23, charPrefixed.length());
        assertTrue(charPrefixed.matches("^R20260405170203[0-9a-f]{8}$"));
    }

    @Test
    void nextRejectsNullPrefixAndNullInstant() {
        Instant now = Instant.parse("2026-04-05T06:07:08Z");

        NullPointerException nullPrefix = assertThrows(NullPointerException.class, () -> DocumentNumbers.next(null, now));
        assertEquals("prefix", nullPrefix.getMessage());

        NullPointerException nullInstantForString = assertThrows(NullPointerException.class, () -> DocumentNumbers.next("RF", null));
        assertEquals("now", nullInstantForString.getMessage());

        NullPointerException nullInstantForChar = assertThrows(NullPointerException.class, () -> DocumentNumbers.next('P', null));
        assertEquals("now", nullInstantForChar.getMessage());
    }

    @Test
    void nextGeneratesUniqueNumbersForSameInstant() {
        Instant now = Instant.EPOCH;
        int count = 100;
        Set<String> generated = new HashSet<>(count);

        for (int i = 0; i < count; i++) {
            generated.add(DocumentNumbers.next("RF", now));
        }

        assertEquals(count, generated.size());
    }
}
