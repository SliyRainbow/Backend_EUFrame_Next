package com.eypasoft.euframe.objectstorage;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * What every storage adapter has to do, whichever vendor it talks to. Each adapter's contract test extends this
 * class and hands over a provider; the strategy and capabilities the provider declares decide which checks apply.
 * A declared capability must work end to end; an operation the provider does not declare must be refused with
 * {@link UnsupportedStorageOperationException}, never half done. A new adapter is finished when it passes this.
 */
public abstract class ObjectStorageProviderContract {

    private static final OkHttpClient BROWSER = new OkHttpClient();

    /** A provider over a location this test may write to. */
    protected abstract ObjectStorageProvider provider();

    /** A read-only location (objects reach browsers some other way) must refuse every write. */
    protected boolean acceptsUploads() {
        return true;
    }

    @Test
    void declaresAConsistentDescriptor() {
        ProviderDescriptor descriptor = provider().describe();

        assertThat(descriptor.locationCode()).isNotBlank();
        assertThat(descriptor.supports(StorageCapability.BROWSER_DIRECT_UPLOAD))
                .as("only direct multipart uploads hand out browser upload grants")
                .isEqualTo(descriptor.strategy() == UploadStrategy.DIRECT_MULTIPART);
        if (acceptsUploads()) {
            StorageConstraints.PartLayout layout = descriptor.constraints().planParts(1);
            assertThat(layout.totalParts()).isOne();
        }
    }

    @Test
    void refusesWhatItDoesNotDeclare() {
        ObjectStorageProvider provider = provider();
        ProviderDescriptor descriptor = provider.describe();
        StorageObjectRef missing = StorageObjectRef.ofKey("contract/missing-" + UUID.randomUUID() + ".bin");
        UploadContext anyUpload = new UploadContext("contract/any.bin", "upload-id", 4, "application/octet-stream", 4, 1);

        if (!descriptor.supports(StorageCapability.BROWSER_DIRECT_UPLOAD)) {
            assertThatThrownBy(() -> provider.authorizePart(anyUpload, 1, 4))
                    .isInstanceOf(UnsupportedStorageOperationException.class);
        }
        if (!descriptor.supports(StorageCapability.TEMPORARY_READ_URL)) {
            assertThatThrownBy(() -> provider.createReadGrant(
                    new ReadGrantCommand(missing, ReadGrantCommand.Disposition.INLINE, "missing.bin", Duration.ofMinutes(1))))
                    .isInstanceOf(UnsupportedStorageOperationException.class);
        }
        if (!descriptor.supports(StorageCapability.HEAD_OBJECT)) {
            assertThatThrownBy(() -> provider.headObject(missing)).isInstanceOf(UnsupportedStorageOperationException.class);
        }
        if (!descriptor.supports(StorageCapability.DELETE_OBJECT)) {
            assertThatThrownBy(() -> provider.deleteObject(missing)).isInstanceOf(UnsupportedStorageOperationException.class);
        }
        if (!descriptor.supports(StorageCapability.RANGE_READ)) {
            assertThatThrownBy(() -> provider.openObjectRange(missing,
                    new ObjectReadRange(0, 1, new ObjectStat(1, null, null, null))))
                    .isInstanceOf(UnsupportedStorageOperationException.class);
        }
        if (!acceptsUploads()) {
            assertThatThrownBy(() -> provider.initiateUpload(command("contract/refused.bin", 4)))
                    .isInstanceOf(UnsupportedStorageOperationException.class);
            assertThatThrownBy(() -> provider.uploadProxyPart(anyUpload, 1, 4, new ByteArrayInputStream(new byte[4])))
                    .isInstanceOf(UnsupportedStorageOperationException.class);
        }
    }

    @Test
    void storesReadsAndDeletesAnObjectSentInParts() throws IOException {
        assumeTrue(acceptsUploads(), "read-only location");
        ObjectStorageProvider provider = provider();
        ProviderDescriptor descriptor = provider.describe();
        byte[] content = bytes(Math.toIntExact(descriptor.constraints().recommendedPartSize()) + 17);
        UploadContext upload = initiate(provider, uniqueKey(), content.length);
        assertThat(upload.totalParts()).as("the object needs more than one part").isGreaterThan(1);

        for (int part = 1; part <= upload.totalParts(); part++) sendPart(provider, upload, part, slice(content, upload, part));
        if (descriptor.supports(StorageCapability.LIST_PARTS)) {
            assertThat(provider.listParts(upload)).extracting(StoredPart::partNumber)
                    .containsExactlyElementsOf(IntStream.rangeClosed(1, upload.totalParts()).boxed().toList());
        }
        CompletedObject completed = provider.completeUpload(upload);
        assertThat(completed.byteSize()).isEqualTo(content.length);
        // 完成可以重放：同一个上传再完成一次，得到同一个对象
        assertThat(provider.completeUpload(upload).object()).isEqualTo(completed.object());
        provider.confirmRegistration(completed.object());

        if (descriptor.supports(StorageCapability.HEAD_OBJECT)) {
            assertThat(provider.headObject(completed.object())).map(ObjectStat::byteSize).contains((long) content.length);
        }
        if (descriptor.supports(StorageCapability.BOUNDED_PREFIX_READ)) {
            ObjectStat stat = provider.headObject(completed.object()).orElseThrow();
            byte[] prefix = provider.readObjectPrefix(completed.object(), stat, 4096).orElseThrow();
            assertThat(prefix).isEqualTo(java.util.Arrays.copyOf(content, Math.min(4096, content.length)));
        }
        try (InputStream stored = provider.openObjectForInspection(completed.object())) {
            assertThat(stored.readAllBytes()).isEqualTo(content);
        }
        if (descriptor.supports(StorageCapability.RANGE_READ)) {
            ObjectStat stat = provider.headObject(completed.object()).orElseThrow();
            int offset = content.length - 17;
            try (InputStream stored = provider.openObjectRange(completed.object(), new ObjectReadRange(offset, 17, stat))) {
                assertThat(stored.readNBytes(17)).isEqualTo(Arrays.copyOfRange(content, offset, content.length));
            }
            int midLength = Math.min(11, content.length - 2);
            try (InputStream midRange = provider.openObjectRange(completed.object(), new ObjectReadRange(1, midLength, stat))) {
                assertThat(midRange.readAllBytes()).isEqualTo(Arrays.copyOfRange(content, 1, 1 + midLength));
            }
        }
        if (descriptor.supports(StorageCapability.TEMPORARY_READ_URL)) {
            ReadGrant grant = provider.createReadGrant(new ReadGrantCommand(completed.object(),
                    ReadGrantCommand.Disposition.ATTACHMENT, "contract.bin", Duration.ofMinutes(5)));
            assertThat(grant.url()).startsWith("http");
            assertThat(grant.expiresAt()).isAfter(Instant.now());
        }
        if (descriptor.supports(StorageCapability.DELETE_OBJECT)) {
            provider.deleteObject(completed.object());
            if (descriptor.supports(StorageCapability.HEAD_OBJECT)) assertThat(provider.headObject(completed.object())).isEmpty();
            // 删除可以重放：对象已经不在也不报错
            provider.deleteObject(completed.object());
        }
    }

    @Test
    void abortingAnUploadTwiceIsHarmless() throws IOException {
        assumeTrue(acceptsUploads() && provider().describe().supports(StorageCapability.ABORT_UPLOAD), "no abort");
        ObjectStorageProvider provider = provider();
        UploadContext upload = initiate(provider, uniqueKey(), 64);
        sendPart(provider, upload, 1, bytes(64));

        provider.abortUpload(upload);
        provider.abortUpload(upload);
    }

    @Test
    void aMissingObjectHasNoStat() {
        assumeTrue(provider().describe().supports(StorageCapability.HEAD_OBJECT), "no head");
        assertThat(provider().headObject(StorageObjectRef.ofKey("contract/missing-" + UUID.randomUUID() + ".bin"))).isEmpty();
    }

    @Test
    void refusesAPartOfTheWrongLength() {
        assumeTrue(acceptsUploads() && provider().describe().strategy() != UploadStrategy.DIRECT_MULTIPART,
                "direct uploads bind the length into the browser's grant");
        ObjectStorageProvider provider = provider();
        UploadContext upload = initiate(provider, uniqueKey(), 10);

        assertThatThrownBy(() -> provider.uploadProxyPart(upload, 1, 9, new ByteArrayInputStream(new byte[9])))
                .isInstanceOfSatisfying(ObjectStorageException.class,
                        refused -> assertThat(refused.kind()).isEqualTo(ObjectStorageException.ErrorKind.PARTS_INCONSISTENT));
        provider.abortUpload(upload);
    }

    /** Sends one part the way this provider expects: the browser PUTs to a grant, or the backend relays it. */
    protected void sendPart(ObjectStorageProvider provider, UploadContext upload, int partNumber, byte[] bytes)
            throws IOException {
        if (provider.describe().strategy() != UploadStrategy.DIRECT_MULTIPART) {
            provider.uploadProxyPart(upload, partNumber, bytes.length, new ByteArrayInputStream(bytes));
            return;
        }
        PartUploadGrant grant = provider.authorizePart(upload, partNumber, bytes.length);
        Request.Builder request = new Request.Builder().url(grant.url()).method(grant.method(), RequestBody.create(bytes, null));
        grant.headers().forEach(request::header);
        try (Response response = BROWSER.newCall(request.build()).execute()) {
            assertThat(response.isSuccessful()).as("browser PUT of part %d: HTTP %d", partNumber, response.code()).isTrue();
        }
    }

    private static UploadContext initiate(ObjectStorageProvider provider, String key, long size) {
        InitiatedUpload initiated = provider.initiateUpload(command(key, size));
        return new UploadContext(key, initiated.providerUploadId(), size, "application/octet-stream",
                initiated.layout().partSize(), initiated.layout().totalParts());
    }

    private static InitiateUploadCommand command(String key, long size) {
        return new InitiateUploadCommand(key, size, "application/octet-stream", "contract.bin");
    }

    private static byte[] slice(byte[] content, UploadContext upload, int partNumber) {
        int from = Math.toIntExact((partNumber - 1) * upload.partSize());
        return Arrays.copyOfRange(content, from, from + Math.toIntExact(upload.expectedPartLength(partNumber)));
    }

    private static byte[] bytes(int size) {
        byte[] content = new byte[size];
        for (int i = 0; i < size; i++) content[i] = (byte) (i * 31 + 7);
        return content;
    }

    private static String uniqueKey() {
        return "contract/" + UUID.randomUUID() + ".bin";
    }
}
