package com.eypasoft.euframe.objectstorage;

/** A non-empty byte interval within the object metadata already read by the caller. */
public record ObjectReadRange(long offset, long length, ObjectStat expected) {
    public ObjectReadRange {
        if (expected == null || offset < 0 || length <= 0 || offset >= expected.byteSize()
                || length > expected.byteSize() - offset) {
            throw new IllegalArgumentException("Read range must fit within the object");
        }
    }

    public long endInclusive() { return offset + length - 1; }

    public String requestHeader() { return "bytes=" + offset + "-" + endInclusive(); }

    public String responseHeader() { return "bytes " + offset + "-" + endInclusive() + "/" + expected.byteSize(); }
}
