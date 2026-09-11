package com.eypasoft.euframe.objectstorage.internal;

import com.eypasoft.euframe.objectstorage.ObjectStorageException;
import com.eypasoft.euframe.objectstorage.StoredPart;
import com.eypasoft.euframe.objectstorage.UploadContext;

import java.util.List;

/**
 * 服务端分片核对：编号连续、单片大小符合布局、总大小等于申报值。
 * 所有 provider 在 complete 前必须通过本校验，不信任客户端提交的任何数据。
 */
public final class PartVerification {

    private PartVerification() {
    }

    public static void verify(UploadContext upload, List<StoredPart> parts) {
        if (upload == null || parts == null) {
            throw inconsistent("upload and parts must not be null");
        }
        if (parts.size() != upload.totalParts()) {
            throw inconsistent("expected " + upload.totalParts() + " parts but found " + parts.size());
        }
        long total = 0;
        for (int i = 0; i < parts.size(); i++) {
            StoredPart part = parts.get(i);
            if (part == null) throw inconsistent("part at index " + i + " is null");
            if (part.partNumber() != i + 1) {
                throw inconsistent("part numbers are not contiguous at index " + i);
            }
            long expected = upload.expectedPartLength(part.partNumber());
            if (part.byteSize() != expected) {
                throw inconsistent(
                        "part " + part.partNumber() + " size " + part.byteSize() + " != expected " + expected);
            }
            try {
                total = Math.addExact(total, part.byteSize());
            } catch (ArithmeticException e) {
                throw inconsistent("assembled size exceeds supported range");
            }
        }
        if (total != upload.byteSize()) {
            throw inconsistent("assembled size " + total + " != declared size " + upload.byteSize());
        }
    }

    private static ObjectStorageException inconsistent(String message) {
        return new ObjectStorageException(ObjectStorageException.ErrorKind.PARTS_INCONSISTENT, message);
    }
}
