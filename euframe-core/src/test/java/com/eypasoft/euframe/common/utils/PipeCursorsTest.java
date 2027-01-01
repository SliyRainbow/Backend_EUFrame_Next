package com.eypasoft.euframe.common.utils;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** {@link PipeCursors} 单元测试。 */
class PipeCursorsTest {

    @Test
    void roundTripsPipeDelimitedPartsWithoutBase64Padding() {
        String cursor = PipeCursors.encode("v1", "1758780000123456", "CONTENT", "42");

        assertFalse(cursor.contains("="));
        assertEquals(
                Base64.getUrlEncoder().withoutPadding().encodeToString("v1|1758780000123456|CONTENT|42".getBytes(StandardCharsets.UTF_8)),
                cursor
        );
        assertArrayEquals(new String[] {"v1", "1758780000123456", "CONTENT", "42"}, PipeCursors.decode(cursor));
    }

    @Test
    void roundTripsUtf8Values() {
        String cursor = PipeCursors.encode("c1", "分类-测试", "99");

        assertArrayEquals(new String[] {"c1", "分类-测试", "99"}, PipeCursors.decode(cursor));
    }

    @Test
    void preservesEmptyMiddleAndTrailingFields() {
        String cursor = PipeCursors.encode("r3", "123", "0", "all", "", "");

        String[] parts = PipeCursors.decode(cursor);
        assertArrayEquals(new String[] {"r3", "123", "0", "all", "", ""}, parts);
        assertArrayEquals(parts, PipeCursors.decodeVersioned(cursor, "r3", 6));
    }

    @Test
    void decodeRejectsInvalidBase64AndNull() {
        assertThrows(IllegalArgumentException.class, () -> PipeCursors.decode(null));
        assertThrows(IllegalArgumentException.class, () -> PipeCursors.decode("%%%"));
        assertThrows(IllegalArgumentException.class, () -> PipeCursors.decode("not-base64!"));
    }

    @Test
    void decodeVersionedAcceptsMatchingVersionAndPartCount() {
        String cursor = PipeCursors.encode("h1", "1758780000000000", "42");

        assertArrayEquals(new String[] {"h1", "1758780000000000", "42"}, PipeCursors.decodeVersioned(cursor, "h1", 3));
    }

    @Test
    void decodeVersionedRejectsWrongVersionPrefix() {
        String cursor = PipeCursors.encode("h2", "1758780000000000", "42");

        assertThrows(IllegalArgumentException.class, () -> PipeCursors.decodeVersioned(cursor, "h1", 3));
    }

    @Test
    void decodeVersionedRejectsWrongPartCounts() {
        String tooFew = PipeCursors.encode("h1", "1758780000000000");
        String tooMany = PipeCursors.encode("h1", "1758780000000000", "42", "extra");

        assertThrows(IllegalArgumentException.class, () -> PipeCursors.decodeVersioned(tooFew, "h1", 3));
        assertThrows(IllegalArgumentException.class, () -> PipeCursors.decodeVersioned(tooMany, "h1", 3));
        assertThrows(IllegalArgumentException.class, () -> PipeCursors.decodeVersioned("", "h1", 3));
    }

    @Test
    void decodeVersionedRejectsInvalidBase64AndNull() {
        assertThrows(IllegalArgumentException.class, () -> PipeCursors.decodeVersioned(null, "h1", 3));
        assertThrows(IllegalArgumentException.class, () -> PipeCursors.decodeVersioned("%%%", "h1", 3));
    }
}
