package com.eypasoft.euframe.objectstorage;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StorageConstraintsTest {

    @Test
    void plansSingleAndMultipartLayoutsWithinLimits() {
        long mib = 1024L * 1024;
        StorageConstraints constraints = constraints(100 * mib, mib, 10 * mib, 2 * mib, 10);

        StorageConstraints.PartLayout single = constraints.planParts(mib);
        assertEquals(2 * mib, single.partSize());
        assertEquals(1, single.totalParts());
        assertEquals(mib, single.expectedPartLength(mib, 1));

        StorageConstraints.PartLayout multipart = constraints.planParts(100 * mib);
        assertEquals(10 * mib, multipart.partSize());
        assertEquals(10, multipart.totalParts());
        assertEquals(10 * mib, multipart.expectedPartLength(100 * mib, 10));
    }

    @Test
    void usesExactSizeWhenMibRoundingWouldExceedMaximumPartSize() {
        StorageConstraints constraints = constraints(31, 3, 10, 4, 4);

        StorageConstraints.PartLayout layout = constraints.planParts(31);

        assertEquals(8, layout.partSize());
        assertEquals(4, layout.totalParts());
        assertEquals(7, layout.expectedPartLength(31, 4));
    }

    @Test
    void rejectsConstraintsThatCannotRepresentMaximumObject() {
        assertThrows(IllegalArgumentException.class,
                () -> constraints(101, 1, 10, 1, 10));
    }

    @Test
    void plansNearLongMaximumWithoutOverflow() {
        StorageConstraints constraints = constraints(
                Long.MAX_VALUE, 1, Long.MAX_VALUE, 1, 1);

        StorageConstraints.PartLayout layout = constraints.planParts(Long.MAX_VALUE);

        assertEquals(Long.MAX_VALUE, layout.partSize());
        assertEquals(1, layout.totalParts());
        assertEquals(Long.MAX_VALUE, layout.expectedPartLength(Long.MAX_VALUE, 1));
    }

    @Test
    void rejectsInvalidPartLayoutsAndMismatchedUploadContexts() {
        assertThrows(IllegalArgumentException.class,
                () -> new StorageConstraints.PartLayout(0, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new StorageConstraints.PartLayout(1, 0));
        assertThrows(IllegalStateException.class,
                () -> new StorageConstraints.PartLayout(5, 2).expectedPartLength(5, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new UploadContext("key", "upload", 11, "application/octet-stream", 5, 2));
    }

    @Test
    void rejectsOutOfBoundsObjectsAndPartNumbers() {
        StorageConstraints constraints = constraints(100, 1, 25, 10, 4);
        StorageConstraints.PartLayout layout = constraints.planParts(21);

        assertThrows(IllegalArgumentException.class, () -> constraints.planParts(0));
        assertThrows(IllegalArgumentException.class, () -> constraints.planParts(101));
        assertThrows(IllegalArgumentException.class, () -> layout.expectedPartLength(21, 0));
        assertThrows(IllegalArgumentException.class, () -> layout.expectedPartLength(21, 4));
    }

    private static StorageConstraints constraints(
            long maxObjectSize,
            long minPartSize,
            long maxPartSize,
            long recommendedPartSize,
            int maxParts
    ) {
        return new StorageConstraints(
                maxObjectSize,
                minPartSize,
                maxPartSize,
                recommendedPartSize,
                maxParts,
                Duration.ofMinutes(15),
                Duration.ofHours(1));
    }
}
