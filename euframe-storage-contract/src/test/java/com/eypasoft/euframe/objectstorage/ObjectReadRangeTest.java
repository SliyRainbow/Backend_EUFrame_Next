package com.eypasoft.euframe.objectstorage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ObjectReadRangeTest {
    @Test
    void headersPreserveOffsetsBeyondIntegerRangeWithoutOverflow() {
        var range = new ObjectReadRange(Long.MAX_VALUE - 3, 3, new ObjectStat(Long.MAX_VALUE, null, null, null));
        assertEquals("bytes=9223372036854775804-9223372036854775806", range.requestHeader());
        assertEquals("bytes 9223372036854775804-9223372036854775806/9223372036854775807", range.responseHeader());
    }

    @ParameterizedTest
    @CsvSource({"-1,1", "0,0", "10,1", "9,2", "1,9223372036854775807"})
    void rejectsEmptyOutsideAndOverflowingRanges(long offset, long length) {
        assertThrows(IllegalArgumentException.class, () -> new ObjectReadRange(offset, length,
                new ObjectStat(10, null, null, null)));
    }
}
