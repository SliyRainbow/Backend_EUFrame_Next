package com.eypasoft.euframe.objectstorage.pan123;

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
import com.eypasoft.euframe.objectstorage.UploadStrategy;
import com.eypasoft.euframe.objectstorage.internal.PartStagingArea;
import com.eypasoft.euframe.objectstorage.pan123.Pan123OpenApiClient.CreatedFile;
import com.eypasoft.euframe.objectstorage.pan123.Pan123UploadJournal.Entry;
import com.eypasoft.euframe.objectstorage.pan123.Pan123UploadJournal.Pending;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.OkHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * 123 云盘 OpenAPI V2 provider（MANAGED_MULTIPART）。
 *
 * <p>浏览器把分片 PUT 给后端（暂存在 {@link PartStagingArea}），complete 时拼接完整文件、计算 MD5 后按官方协议上传：
 * create → slice → upload_complete（{@link Pan123OpenApiClient}）。平台 access token 绝不下发浏览器。</p>
 *
 * <p>失败清理：complete 过程中一旦拿到远端 preuploadID/fileID 即记入 {@link Pan123UploadJournal}，
 * 由装配层定时核对业务登记后兜底回收。</p>
 */
public class Pan123StorageProvider implements ObjectStorageProvider {

    private static final Logger log = LoggerFactory.getLogger(Pan123StorageProvider.class);

    /** 123 云盘单文件上限 10 GiB；分片布局与本地暂存一致。 */
    private static final long MAX_OBJECT_SIZE = 10L * 1024 * 1024 * 1024;
    private static final long MIN_PART_SIZE = 1024L * 1024;
    private static final long MAX_PART_SIZE = 512L * 1024 * 1024;
    private static final long RECOMMENDED_PART_SIZE = 8L * 1024 * 1024;
    private static final int MAX_PARTS = 10_000;
    /** 123 云盘下载地址实际有效期未在文档承诺，按保守值对外声明。 */
    private static final Duration READ_GRANT_TTL = Duration.ofMinutes(10);

    private final String locationCode;
    private final PartStagingArea staging;
    private final Pan123OpenApiClient api;
    private final Pan123UploadJournal journal;
    private final ProviderDescriptor descriptor;

    public Pan123StorageProvider(String locationCode, Pan123StorageProperties properties, ObjectMapper objectMapper) {
        this(locationCode, properties, objectMapper, defaultHttpClient());
    }

    public Pan123StorageProvider(String locationCode, Pan123StorageProperties properties, ObjectMapper objectMapper,
                                 OkHttpClient http) {
        this.locationCode = locationCode;
        this.staging = new PartStagingArea(properties.stagingRoot().resolve("multipart"));
        this.api = new Pan123OpenApiClient(properties, objectMapper, http);
        this.journal = new Pan123UploadJournal(properties.stagingRoot().resolve("orphan-journal"), objectMapper);
        this.descriptor = new ProviderDescriptor(
                locationCode,
                "0",
                UploadStrategy.MANAGED_MULTIPART,
                Set.of(
                        StorageCapability.LIST_PARTS,
                        StorageCapability.ABORT_UPLOAD,
                        StorageCapability.HEAD_OBJECT,
                        StorageCapability.RANGE_READ,
                        StorageCapability.TEMPORARY_READ_URL,
                        StorageCapability.DELETE_OBJECT
                ),
                new StorageConstraints(
                        MAX_OBJECT_SIZE, MIN_PART_SIZE, MAX_PART_SIZE, RECOMMENDED_PART_SIZE, MAX_PARTS,
                        Duration.ofMinutes(30), READ_GRANT_TTL
                )
        );
    }

    private static OkHttpClient defaultHttpClient() {
        return new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(5, TimeUnit.MINUTES)
                .readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(10, TimeUnit.MINUTES)
                .build();
    }

    @Override
    public ProviderDescriptor describe() {
        return descriptor;
    }

    @Override
    public InitiatedUpload initiateUpload(InitiateUploadCommand command) {
        // 123 云盘的 create 需要整文件 MD5，只能在 complete 阶段调用；
        // 此处仅建立本地暂存上下文，providerUploadId 即暂存 ID。
        StorageConstraints.PartLayout layout = descriptor.constraints().planParts(command.byteSize());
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
        try {
            Optional<Entry> started = journal.forStaging(upload.providerUploadId());
            if (started.isPresent()) return resume(upload, started.get());
        } catch (IOException failure) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT, "Unable to resume managed upload", failure);
        }
        if (!staging.exists(upload.providerUploadId())) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.UPLOAD_NOT_FOUND, "multipart staging not found");
        }
        Path assembled = staging.assemble(upload);
        try {
            String md5 = Pan123OpenApiClient.md5(assembled, 0, upload.byteSize());
            CreatedFile created = api.createFile(upload.storageKey(), md5, upload.byteSize());
            long fileId;
            if (created.reused()) {
                fileId = requirePositiveFileId(created.fileId());
                journal.recordFile(upload.providerUploadId(), null, fileId);
            } else {
                journal.recordPreupload(new Entry(upload.providerUploadId(), created.preuploadId(), null, Instant.now(),
                        created.sliceSize(), created.servers()));
                api.uploadSlices(assembled, created);
                fileId = api.awaitUploadComplete(created.preuploadId());
                journal.recordFile(upload.providerUploadId(), created.preuploadId(), fileId);
            }
            staging.cleanup(upload.providerUploadId());
            return new CompletedObject(new StorageObjectRef(upload.storageKey(), Long.toString(fileId)), upload.byteSize(), md5);
        } catch (IOException failure) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT, "123Pan managed upload failed", failure);
        }
    }

    /** An earlier attempt got as far as a preupload or a file: send the remaining slices again, or just finish. */
    private CompletedObject resume(UploadContext upload, Entry started) throws IOException {
        if (started.fileId() == null && started.sliceSize() > 0 && !started.servers().isEmpty()) {
            List<String> servers = new ArrayList<>();
            for (String server : started.servers()) servers.add(api.trustedUploadServer(server));
            api.uploadSlices(staging.assemble(upload),
                    new CreatedFile(false, null, started.preuploadId(), started.sliceSize(), servers));
        }
        long fileId = started.fileId() != null ? started.fileId() : api.awaitUploadComplete(started.preuploadId());
        journal.recordFile(started.stagingId(), started.preuploadId(), fileId);
        staging.cleanup(upload.providerUploadId());
        return new CompletedObject(new StorageObjectRef(upload.storageKey(), Long.toString(fileId)), upload.byteSize(), null);
    }

    /** 注册成功后清理孤儿日志（对象已被数据库权威登记）。 */
    @Override
    public void confirmRegistration(StorageObjectRef object) {
        try {
            journal.forgetFile(parseFileId(object.providerObjectId()));
        } catch (IOException failure) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT, "Registration journal cleanup failed", failure);
        }
    }

    @Override
    public void abortUpload(UploadContext upload) {
        staging.cleanup(upload.providerUploadId());
        // 远端 preupload 若已创建，由孤儿日志定时回收
    }

    @Override
    public void cleanupUpload(UploadContext upload, String providerObjectId) {
        try {
            Long fileId = providerObjectId == null ? null : parseFileId(providerObjectId);
            Optional<Entry> started = journal.forStaging(upload.providerUploadId());
            if (fileId == null && started.isPresent()) {
                // The platform has no API to abort a preupload. Finish it from the parts still staged here, then
                // trash it: polling an incomplete remote upload alone cannot progress.
                fileId = started.get().fileId() != null ? started.get().fileId()
                        : parseFileId(completeUpload(upload).object().providerObjectId());
            }
            if (fileId != null) {
                api.trash(fileId);
                confirmRegistration(new StorageObjectRef(upload.storageKey(), fileId.toString()));
            }
            journal.forgetStaging(upload.providerUploadId());
            staging.cleanup(upload.providerUploadId());
        } catch (IOException failure) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT, "Managed cleanup pending", failure);
        }
    }

    @Override
    public void cleanupUninitializedUpload(InitiateUploadCommand command) {
        // Initialization is local only; remote create occurs in COMPLETE work.
        staging.cleanup(PartStagingArea.uploadIdForKey(command.storageKey()));
    }

    @Override
    public Optional<ObjectStat> headObject(StorageObjectRef object) {
        if (object.providerObjectId() == null) return Optional.empty();
        long fileId = parseFileId(object.providerObjectId());
        try {
            return api.stat(fileId);
        } catch (IOException failure) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT, "123Pan head object failed", failure);
        }
    }

    @Override
    public InputStream openObjectForInspection(StorageObjectRef object) {
        String url = downloadUrl(object);
        try {
            return api.openDownload(url);
        } catch (IOException failure) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT, "123Pan download stream failed", failure);
        }
    }

    @Override
    public ReadGrant createReadGrant(ReadGrantCommand command) {
        return new ReadGrant(downloadUrl(command.object()), Instant.now().plus(READ_GRANT_TTL));
    }

    @Override
    public InputStream openObjectRange(StorageObjectRef object, ObjectReadRange range) {
        try {
            return api.openDownload(downloadUrl(object), range);
        } catch (IOException failure) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT,
                    "123Pan range stream failed", failure);
        }
    }

    private String downloadUrl(StorageObjectRef object) {
        long fileId = parseFileId(object.providerObjectId());
        try {
            return api.downloadUrl(fileId);
        } catch (IOException failure) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT, "123Pan download info failed", failure);
        }
    }

    @Override
    public void deleteObject(StorageObjectRef object) {
        long fileId = parseFileId(object.providerObjectId());
        try {
            api.trash(fileId);
            journal.forgetFileQuietly(fileId);
        } catch (IOException failure) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT, "123Pan trash failed", failure);
        }
    }

    /** 定时兜底：回收超过延迟窗口仍未登记的远端上传（由装配层经任务租约调度）。 */
    @Override
    public void recoverOrphanedUploads(Predicate<String> isRegistered, Predicate<String> isUploadAbandoned) {
        for (Pending pending : journal.dueForRecovery()) {
            Entry entry = pending.entry();
            try {
                if (!isUploadAbandoned.test(entry.stagingId())) continue;
                Long fileId = entry.fileId() != null ? entry.fileId() : api.tryCompleteUpload(entry.preuploadId());
                if (fileId == null) continue;
                // A crash may occur after the database commits but before journal cleanup.
                // If the query fails, leave both object and journal intact for a later pass.
                boolean registered = isRegistered.test(Long.toString(fileId));
                if (!registered) api.trash(fileId);
                journal.forgetRecovered(pending, fileId);
                log.info("Recovered 123Pan upload journal stagingId={} fileId={} registered={}",
                        entry.stagingId(), fileId, registered);
            } catch (Exception failure) {
                log.warn("Unable to recover 123Pan orphan journal {}", pending.path().getFileName(), failure);
            }
        }
    }

    private static long parseFileId(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,18}")) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.OBJECT_NOT_FOUND,
                    "123Pan provider object ID is invalid");
        }
        return Long.parseLong(value);
    }

    private static long requirePositiveFileId(Long value) throws IOException {
        if (value == null || value <= 0) throw new IOException("123Pan response is missing fileID");
        return value;
    }
}
