package com.eypasoft.euframe.objectstorage.internal;

import com.eypasoft.euframe.objectstorage.ObjectStorageException;
import com.eypasoft.euframe.objectstorage.StoredPart;
import com.eypasoft.euframe.objectstorage.UploadContext;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PartVerificationTest {

    private static final UploadContext UPLOAD =
            new UploadContext("objects/test.bin", "upload-id", 11, "application/octet-stream", 5, 3);

    @Test
    void acceptsContiguousPartsWithExpectedSizes() {
        assertDoesNotThrow(() -> PartVerification.verify(UPLOAD, List.of(
                part(1, 5), part(2, 5), part(3, 1))));
    }

    @Test
    void rejectsMissingOutOfOrderAndWrongSizedParts() {
        assertInconsistent(List.of(part(1, 5), part(2, 5)));
        assertInconsistent(List.of(part(1, 5), part(3, 1), part(2, 5)));
        assertInconsistent(List.of(part(1, 5), part(2, 4), part(3, 2)));
    }

    private static void assertInconsistent(List<StoredPart> parts) {
        ObjectStorageException exception = assertThrows(
                ObjectStorageException.class, () -> PartVerification.verify(UPLOAD, parts));
        assertEquals(ObjectStorageException.ErrorKind.PARTS_INCONSISTENT, exception.kind());
    }

    private static StoredPart part(int number, long size) {
        return new StoredPart(number, size, "etag-" + number, null);
    }
}
