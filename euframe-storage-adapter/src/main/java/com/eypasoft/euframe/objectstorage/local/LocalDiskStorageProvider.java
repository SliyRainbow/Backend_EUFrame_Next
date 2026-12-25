package com.eypasoft.euframe.objectstorage.local;

import com.eypasoft.euframe.objectstorage.CompletedObject;
import com.eypasoft.euframe.objectstorage.InitiateUploadCommand;
import com.eypasoft.euframe.objectstorage.InitiatedUpload;
import com.eypasoft.euframe.objectstorage.ObjectStat;
import com.eypasoft.euframe.objectstorage.ObjectReadRange;
import com.eypasoft.euframe.objectstorage.ObjectStorageException;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.PartUploadGrant;
import com.eypasoft.euframe.objectstorage.ProviderDescriptor;
import com.eypasoft.euframe.objectstorage.ReadGrant;
import com.eypasoft.euframe.objectstorage.ReadGrantCommand;
import com.eypasoft.euframe.objectstorage.StorageCapability;
import com.eypasoft.euframe.objectstorage.StorageConstraints;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import com.eypasoft.euframe.objectstorage.StoredPart;
import com.eypasoft.euframe.objectstorage.UnsupportedStorageOperationException;
import com.eypasoft.euframe.objectstorage.UploadContext;
import com.eypasoft.euframe.objectstorage.internal.PartStagingArea;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 本地磁盘 provider（PROXY_MULTIPART）。
 *
 * <p>分片经后端 PUT 落到私有暂存区（{@link PartStagingArea}），complete 时
 * 按编号顺序拼接并原子落位到对象目录。断点续传依据暂存区磁盘扫描 +
 * 数据库分片记录双重保障。</p>
 *
 * <p>不支持浏览器直传与临时读取地址；投稿媒体的读取由资产授权控制器
 * 以受控 Range 流提供（{@link #resolveForRead}），不公开暴露存储目录。</p>
 */
public class LocalDiskStorageProvider implements ObjectStorageProvider {

    /** 本地磁盘无厂商限制，约束取"对上传体验合理"的值：8MiB 分片、最多 10000 片、单对象 64GiB。 */
    private static final long MIN_PART_SIZE = 1024L * 1024;
    private static final long MAX_PART_SIZE = 512L * 1024 * 1024;
    private static final long RECOMMENDED_PART_SIZE = 8L * 1024 * 1024;
    private static final int MAX_PARTS = 10_000;
    private static final long MAX_OBJECT_SIZE = 64L * 1024 * 1024 * 1024;

    private final String locationCode;
    private final Path root;
    private final PartStagingArea staging;
    private final ProviderDescriptor descriptor;

    public LocalDiskStorageProvider(String locationCode, Path root) {
        this.locationCode = locationCode;
        this.root = root.toAbsolutePath().normalize();
        this.staging = new PartStagingArea(this.root.resolve(".multipart-staging"));
        this.descriptor = new ProviderDescriptor(
                locationCode,
                "",
                com.eypasoft.euframe.objectstorage.UploadStrategy.PROXY_MULTIPART,
                Set.of(
                        StorageCapability.LOCAL_BYTES,
                        StorageCapability.LIST_PARTS,
                        StorageCapability.ABORT_UPLOAD,
                        StorageCapability.HEAD_OBJECT,
                        StorageCapability.RANGE_READ,
                        StorageCapability.DELETE_OBJECT
                ),
                new StorageConstraints(
                        MAX_OBJECT_SIZE, MIN_PART_SIZE, MAX_PART_SIZE, RECOMMENDED_PART_SIZE, MAX_PARTS,
                        Duration.ofMinutes(30), Duration.ofHours(1)
                )
        );
    }

    @Override
    public ProviderDescriptor describe() {
        return descriptor;
    }

    @Override
    public void validateConnection() {
        try {
            Files.createDirectories(root);
            if (!Files.isWritable(root)) throw new IOException("directory is not writable");
        } catch (IOException exception) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.CONFIGURATION,
                    "local storage directory is unavailable", exception);
        }
    }

    @Override
    public InitiatedUpload initiateUpload(InitiateUploadCommand command) {
        StorageConstraints.PartLayout layout = descriptor.constraints().planParts(command.byteSize());
        // key 含会话 UUID，目标已存在意味着编排缺陷而非用户错误
        if (Files.exists(resolve(command.storageKey()))) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.INTERNAL,
                    "target object already exists for key");
        }
        return new InitiatedUpload(staging.initiateForKey(command.storageKey()), layout);
    }

    @Override
    public PartUploadGrant authorizePart(UploadContext upload, int partNumber, long contentLength) {
        throw new UnsupportedStorageOperationException(locationCode, "authorizePart");
    }

    @Override
    public StoredPart uploadProxyPart(UploadContext upload, int partNumber, long contentLength, InputStream content) {
        long expected = upload.expectedPartLength(partNumber);
        if (contentLength != expected) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.PARTS_INCONSISTENT,
                    "part " + partNumber + " length " + contentLength + " does not match layout " + expected);
        }
        return staging.writePart(upload.providerUploadId(), partNumber, contentLength, content);
    }

    @Override
    public List<StoredPart> listParts(UploadContext upload) {
        return staging.listParts(upload.providerUploadId(), upload.totalParts());
    }

    @Override
    public CompletedObject completeUpload(UploadContext upload) {
        Path target = resolve(upload.storageKey());
        if (!staging.exists(upload.providerUploadId())) {
            // 幂等：暂存已清理——若对象已存在且大小一致，视为已完成
            return headObject(StorageObjectRef.ofKey(upload.storageKey()))
                    .filter(stat -> stat.byteSize() == upload.byteSize())
                    .map(stat -> new CompletedObject(
                            StorageObjectRef.ofKey(upload.storageKey()), stat.byteSize(), null))
                    .orElseThrow(() -> new ObjectStorageException(
                            ObjectStorageException.ErrorKind.UPLOAD_NOT_FOUND, "multipart staging not found"));
        }
        Path assembled = staging.assemble(upload);
        try {
            Files.createDirectories(target.getParent());
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("upload execution cancelled");
            moveAtomicallyWithoutOverwrite(assembled, target);
        } catch (java.nio.file.FileAlreadyExistsException e) {
            return headObject(StorageObjectRef.ofKey(upload.storageKey()))
                    .filter(stat -> stat.byteSize() == upload.byteSize())
                    .map(stat -> {
                        staging.cleanup(upload.providerUploadId());
                        return new CompletedObject(StorageObjectRef.ofKey(upload.storageKey()), stat.byteSize(), null);
                    })
                    .orElseThrow(() -> new ObjectStorageException(
                            ObjectStorageException.ErrorKind.INTERNAL, "target object already exists with a different size", e));
        } catch (IOException e) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.INTERNAL,
                    "failed to move assembled object into place", e);
        }
        staging.cleanup(upload.providerUploadId());
        return new CompletedObject(StorageObjectRef.ofKey(upload.storageKey()), upload.byteSize(), null);
    }

    @Override
    public void abortUpload(UploadContext upload) {
        staging.cleanup(upload.providerUploadId());
    }

    @Override
    public void cleanupUninitializedUpload(InitiateUploadCommand command) {
        staging.cleanup(PartStagingArea.uploadIdForKey(command.storageKey()));
        deleteObject(StorageObjectRef.ofKey(command.storageKey()));
    }

    @Override
    public Optional<ObjectStat> headObject(StorageObjectRef object) {
        Path path = resolve(object.storageKey());
        if (!Files.isRegularFile(path)) return Optional.empty();
        try {
            return Optional.of(new ObjectStat(
                    Files.size(path), null, null, Files.getLastModifiedTime(path).toInstant()));
        } catch (IOException e) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.INTERNAL,
                    "failed to stat local object", e);
        }
    }

    @Override
    public InputStream openObjectForInspection(StorageObjectRef object) {
        try {
            return Files.newInputStream(resolve(object.storageKey()));
        } catch (IOException e) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.OBJECT_NOT_FOUND,
                    "object not found: inspection", e);
        }
    }

    @Override
    public ReadGrant createReadGrant(ReadGrantCommand command) {
        throw new UnsupportedStorageOperationException(locationCode, "createReadGrant");
    }

    @Override
    public InputStream openObjectRange(StorageObjectRef object, ObjectReadRange range) {
        try {
            var channel = java.nio.channels.FileChannel.open(resolve(object.storageKey()), java.nio.file.StandardOpenOption.READ);
            try {
                if (channel.size() != range.expected().byteSize()) throw new IOException("Object size changed before read");
                channel.position(range.offset());
                return new BoundedRangeInputStream(java.nio.channels.Channels.newInputStream(channel), range.length());
            } catch (IOException | RuntimeException failure) {
                channel.close();
                throw failure;
            }
        } catch (IOException failure) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT,
                    "local object range could not be opened", failure);
        }
    }

    private static final class BoundedRangeInputStream extends InputStream {
        private final InputStream delegate;
        private long remaining;

        private BoundedRangeInputStream(InputStream delegate, long length) {
            this.delegate = delegate;
            this.remaining = Math.max(0L, length);
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0L) {
                return -1;
            }
            int next = delegate.read();
            if (next >= 0) {
                remaining--;
            }
            return next;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            java.util.Objects.checkFromIndexSize(offset, length, buffer.length);
            if (length == 0) {
                return 0;
            }
            if (remaining <= 0L) {
                return -1;
            }
            int capped = (int) Math.min(length, remaining);
            int read = delegate.read(buffer, offset, capped);
            if (read > 0) {
                remaining -= read;
            }
            return read;
        }

        @Override
        public long skip(long count) throws IOException {
            if (count <= 0L || remaining <= 0L) {
                return 0L;
            }
            long skipped = delegate.skip(Math.min(count, remaining));
            if (skipped > 0L) {
                remaining -= skipped;
            }
            return skipped;
        }

        @Override
        public int available() throws IOException {
            return (int) Math.min(delegate.available(), Math.min(remaining, Integer.MAX_VALUE));
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }

    @Override
    public void deleteObject(StorageObjectRef object) {
        try {
            Files.deleteIfExists(resolve(object.storageKey()));
        } catch (IOException e) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.INTERNAL,
                    "failed to delete local object", e);
        }
    }

    /** 供受控 Range 交付适配器解析对象的物理路径（带越界防护）。 */
    public Path resolveForRead(String storageKey) {
        return resolve(storageKey);
    }

    private Path resolve(String storageKey) {
        Path resolved = root.resolve(storageKey.replace('/', java.io.File.separatorChar)).normalize();
        if (!resolved.startsWith(root)) {
            throw new SecurityException("storage path escapes configured root");
        }
        return resolved;
    }

    private static void moveAtomicallyWithoutOverwrite(Path source, Path target) throws IOException {
        // ATOMIC_MOVE is allowed to replace an existing target on some file systems.
        // A hard-link publishes the completely assembled inode atomically and fails if
        // the target exists. Staging and objects must share a file system.
        Files.createLink(target, source);
        Files.delete(source);
    }
}
