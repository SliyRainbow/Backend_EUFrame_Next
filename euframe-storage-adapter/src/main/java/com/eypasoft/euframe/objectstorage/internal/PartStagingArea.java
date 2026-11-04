package com.eypasoft.euframe.objectstorage.internal;

import com.eypasoft.euframe.objectstorage.ObjectStorageException;
import com.eypasoft.euframe.objectstorage.StoredPart;
import com.eypasoft.euframe.objectstorage.UploadContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 代理/托管分片的本地暂存区（LocalDisk 与 Pan123 共用）。
 *
 * <p>目录布局：{@code {root}/{uploadId}/{partNumber}.part}。写入先落
 * {@code .writing} 临时文件再原子改名，保证列举时只见完整分片。</p>
 */
public final class PartStagingArea {

    private static final Logger log = LoggerFactory.getLogger(PartStagingArea.class);
    private static final Pattern PART_FILE = Pattern.compile("(\\d{1,6})\\.part");

    private final Path root;

    public PartStagingArea(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    /** 创建一次上传的暂存目录，返回新的 uploadId。 */
    public String initiate() {
        return initiateWithId(UUID.randomUUID().toString());
    }

    /** Stable identity lets a terminal DB session recover a lost initialization response. */
    public String initiateForKey(String storageKey) {
        return initiateWithId(uploadIdForKey(storageKey));
    }

    public static String uploadIdForKey(String storageKey) {
        return UUID.nameUUIDFromBytes(storageKey.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }

    private String initiateWithId(String uploadId) {
        try {
            Files.createDirectories(dir(uploadId));
        } catch (IOException e) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.INTERNAL,
                    "failed to create staging directory", e);
        }
        return uploadId;
    }

    /** 写入一个分片；实际字节数与申报不符时失败并清理。 */
    public StoredPart writePart(String uploadId, int partNumber, long contentLength, InputStream content) {
        if (partNumber < 1 || contentLength <= 0 || content == null) {
            throw new IllegalArgumentException("part number, content length and content must be valid");
        }
        Path staging = existingDir(uploadId);
        Path partFile = staging.resolve(partNumber + ".part");
        Path temporary = staging.resolve(partNumber + "." + UUID.randomUUID() + ".writing");
        try {
            long copied;
            try (OutputStream out = Files.newOutputStream(temporary,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
                copied = transferBounded(content, out, contentLength);
            }
            if (copied != contentLength) {
                Files.deleteIfExists(temporary);
                throw new ObjectStorageException(ObjectStorageException.ErrorKind.PARTS_INCONSISTENT,
                        "part " + partNumber + " received " + copied + " bytes, expected " + contentLength);
            }
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("upload execution cancelled");
            moveAtomically(temporary, partFile);
            return new StoredPart(partNumber, contentLength, null, Instant.now());
        } catch (ObjectStorageException e) {
            deleteQuietly(temporary);
            throw e;
        } catch (IOException e) {
            deleteQuietly(temporary);
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.INTERNAL,
                    "failed to persist staged part", e);
        }
    }

    /** 列出已完整落盘的分片，按编号升序。 */
    public List<StoredPart> listParts(String uploadId, int totalParts) {
        Path staging = existingDir(uploadId);
        List<StoredPart> parts = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(staging, "*.part")) {
            for (Path file : stream) {
                var matcher = PART_FILE.matcher(file.getFileName().toString());
                if (!matcher.matches()) continue;
                int partNumber = Integer.parseInt(matcher.group(1));
                if (partNumber < 1 || partNumber > totalParts) continue;
                parts.add(new StoredPart(partNumber, Files.size(file), null,
                        Files.getLastModifiedTime(file).toInstant()));
            }
        } catch (IOException e) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.INTERNAL,
                    "failed to list staged parts", e);
        }
        parts.sort(Comparator.comparingInt(StoredPart::partNumber));
        return parts;
    }

    /**
     * 校验全部分片后按编号顺序拼接为暂存目录内的单一文件并返回其路径。
     * 调用方负责把该文件搬运到最终归宿，然后调用 {@link #cleanup}。
     */
    public Path assemble(UploadContext upload) {
        Path staging = existingDir(upload.providerUploadId());
        List<StoredPart> parts = listParts(upload.providerUploadId(), upload.totalParts());
        PartVerification.verify(upload, parts);
        Path assembled = staging.resolve("assembled-" + UUID.randomUUID() + ".tmp");
        try {
            try (OutputStream out = Files.newOutputStream(assembled,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
                for (StoredPart part : parts) {
                    try (InputStream input = Files.newInputStream(staging.resolve(part.partNumber() + ".part"))) {
                        if (transferBounded(input, out, part.byteSize()) != part.byteSize()) {
                            throw new IOException("staged part size changed during assembly");
                        }
                    }
                }
            }
            if (Files.size(assembled) != upload.byteSize()) {
                throw new ObjectStorageException(ObjectStorageException.ErrorKind.PARTS_INCONSISTENT,
                        "assembled file size mismatch");
            }
            return assembled;
        } catch (IOException e) {
            deleteQuietly(assembled);
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.INTERNAL,
                    "failed to assemble staged parts", e);
        }
    }

    /** 暂存目录是否仍存在（幂等 complete 判定用）。 */
    public boolean exists(String uploadId) {
        return Files.isDirectory(dir(uploadId));
    }

    /** 删除整个暂存目录（abort/完成后清理），幂等。 */
    public void cleanup(String uploadId) {
        Path staging = dir(uploadId);
        if (!Files.isDirectory(staging)) return;
        try (var stream = Files.walk(staging)) {
            for (Path path : stream.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        } catch (IOException | UncheckedIOException e) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT,
                    "failed to clean staging directory", e);
        }
    }

    private Path existingDir(String uploadId) {
        Path staging = dir(uploadId);
        if (!Files.isDirectory(staging)) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.UPLOAD_NOT_FOUND,
                    "multipart staging not found");
        }
        return staging;
    }

    private Path dir(String uploadId) {
        if (!uploadId.matches("[0-9a-fA-F-]{36}")) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.INTERNAL,
                    "invalid staging upload id");
        }
        return root.resolve(uploadId);
    }

    /** 读取不超过 limit 字节，超量立即失败，防止申报值与实际不符。 */
    private static long transferBounded(InputStream in, OutputStream out, long limit) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        int read;
        while ((read = in.read(buffer)) >= 0) {
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("upload execution cancelled");
            total += read;
            if (total > limit) {
                throw new ObjectStorageException(ObjectStorageException.ErrorKind.PARTS_INCONSISTENT,
                        "part content exceeds declared length");
            }
            out.write(buffer, 0, read);
        }
        return total;
    }

    private static void moveAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.debug("failed to delete {} quietly", path, e);
        }
    }
}
