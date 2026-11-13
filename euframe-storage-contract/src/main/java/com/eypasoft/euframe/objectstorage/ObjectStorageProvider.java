package com.eypasoft.euframe.objectstorage;

import java.io.InputStream;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * 供应商无关的对象存储端口，统一分片上传、读取授权及资源回收。
 *
 * <p>小文件按单分片处理，继续执行初始化、上传、完成及取消流程。厂商协议与 SDK
 * 封装在存储适配器中，业务层根据能力描述选择操作。</p>
 *
 * <p>{@link PartUploadGrant} 和 {@link ReadGrant} 仅承载短期授权信息，不得包含长期访问密钥或平台凭据。</p>
 */
public interface ObjectStorageProvider {

    /** 描述本 provider 的身份、上传策略、能力集与硬性约束，供上层协商。 */
    ProviderDescriptor describe();

    /** Perform a provider-specific, non-destructive connectivity check for the admin console. */
    default void validateConnection() {
        // Adapters without a cheap health endpoint may rely on construction-time validation.
    }

    /**
     * 发起一次上传，创建 provider 侧的 multipart 上传上下文。
     *
     * <p>实现必须根据 {@link InitiateUploadCommand#byteSize()} 与自身约束
     * 计算出实际的分片布局（partSize/totalParts）。失败时不得遗留可见对象。</p>
     */
    InitiatedUpload initiateUpload(InitiateUploadCommand command);

    /**
     * 为指定分片签发直传授权（仅 {@link UploadStrategy#DIRECT_MULTIPART} 支持）。
     *
     * <p>实现必须把 {@code contentLength} 纳入签名（或等效机制），使实际上传
     * 大小与申报不一致的请求被存储服务直接拒绝，防止绕过配额。</p>
     *
     * @throws UnsupportedStorageOperationException 若 provider 不支持浏览器直传
     */
    PartUploadGrant authorizePart(UploadContext upload, int partNumber, long contentLength);

    /**
     * 代理上传一个分片（{@link UploadStrategy#PROXY_MULTIPART} /
     * {@link UploadStrategy#MANAGED_MULTIPART} 使用），字节流经过应用服务器。
     *
     * @throws UnsupportedStorageOperationException 若 provider 只支持直传
     */
    StoredPart uploadProxyPart(UploadContext upload, int partNumber, long contentLength, InputStream content);

    /**
     * 列出 provider 侧已成功持久化的分片（断点续传的事实来源）。
     * 实现必须自动翻页，返回全量分片。
     */
    List<StoredPart> listParts(UploadContext upload);

    /**
     * 完成上传。实现必须<b>自行核对</b> provider 侧真实分片
     * （分片编号连续、单片大小符合布局、总大小等于申报值），不得信任
     * 调用方传入的任何 ETag 列表。
     *
     * <p>必须幂等：上传上下文已不存在但目标对象已存在且大小一致时，
     * 视为已完成并正常返回。</p>
     */
    CompletedObject completeUpload(UploadContext upload);

    /**
     * 放弃上传并回收 provider 侧已上传的分片。必须幂等：
     * 上传上下文已不存在时静默成功。
     */
    void abortUpload(UploadContext upload);

    /** Called only for a durably terminal, unregistered upload; must be retryable. */
    default void cleanupUpload(UploadContext upload, String providerObjectId) {
        abortUpload(upload);
        StorageObjectRef object = new StorageObjectRef(upload.storageKey(), providerObjectId);
        if (headObject(object).isPresent()) deleteObject(object);
    }

    /** Recover an initialization whose response was lost before its upload ID was persisted.
     * The storage key belongs exclusively to this terminal session. Unsupported recovery must
     * throw so the durable work remains visible instead of falsely acknowledging cleanup.
     */
    default void cleanupUninitializedUpload(InitiateUploadCommand command) {
        throw new UnsupportedStorageOperationException(describe().locationCode(), "cleanupUninitializedUpload");
    }

    /** 查询对象元信息；对象不存在时返回 empty，而不是抛异常。 */
    Optional<ObjectStat> headObject(StorageObjectRef object);

    default Optional<byte[]> readObjectPrefix(StorageObjectRef object, ObjectStat expected, int maxBytes) {
        return Optional.empty();
    }

    /**
     * 以受控流方式打开对象内容，供服务端校验文本格式或在不支持范围读取时校验内容与摘要。
     * 调用方负责关闭流。
     */
    InputStream openObjectForInspection(StorageObjectRef object);

    /**
     * Open at the requested byte offset without downloading the preceding bytes.
     * The caller reads at most {@link ObjectReadRange#length()} bytes and closes the stream;
     * closing early must release the transport without draining the remaining object.
     * Providers declaring {@link StorageCapability#RANGE_READ} must implement this operation.
     */
    default InputStream openObjectRange(StorageObjectRef object, ObjectReadRange range) {
        throw new UnsupportedStorageOperationException(describe().locationCode(), "openObjectRange");
    }

    /**
     * 为对象签发短期读取授权（预览/下载）。
     *
     * @throws UnsupportedStorageOperationException 若 provider 不支持临时读取地址
     */
    ReadGrant createReadGrant(ReadGrantCommand command);

    /**
     * 通知 provider 对象已完成业务登记，可以清理由完成上传保留的恢复信息。
     * 默认无操作；需要延迟回收语义的 provider 可覆盖。
     */
    default void confirmRegistration(StorageObjectRef object) {
    }

    /**
     * 周期性兜底回收进程崩溃/中断遗留的上传临时状态（本地暂存、孤儿日志等），
     * 这部分状态不体现在业务数据库会话里。默认无操作；持有本地恢复状态的 provider 应覆盖。
     * 由装配层调度器在任务租约下定时调用，实现必须幂等、单次执行有界。
     */
    default void recoverOrphanedUploads(Predicate<String> isRegistered, Predicate<String> isUploadAbandoned) {
    }

    /** 删除对象。必须幂等：对象不存在时静默成功。 */
    void deleteObject(StorageObjectRef object);
}
