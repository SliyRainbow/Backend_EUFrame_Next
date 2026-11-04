package com.eypasoft.euframe.objectstorage.s3;

import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderContract;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.MinIOContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;

import java.net.URI;
import java.time.Duration;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Against MinIO in a throwaway container: what the browser PUTs goes to real presigned part URLs. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class S3CompatibleStorageProviderContractTest extends ObjectStorageProviderContract {

    private static final String USER = "minioadmin";
    private static final String PASSWORD = "minioadmin123";
    private static final String BUCKET = "storage-contract";

    private MinIOContainer minio;
    private S3CompatibleStorageProvider provider;

    @BeforeAll
    void startMinio() {
        assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker is required for MinIO integration tests");
        minio = new MinIOContainer(DockerImageName.parse("quay.io/minio/minio:RELEASE.2024-12-18T13-15-44Z")
                .asCompatibleSubstituteFor("minio/minio"))
                .withUserName(USER)
                .withPassword(PASSWORD);
        minio.start();
        URI endpoint = URI.create(minio.getS3URL());
        provider = new S3CompatibleStorageProvider("s3-contract", new S3StorageProperties(
                endpoint, "us-east-1", BUCKET, USER, PASSWORD, Duration.ofMinutes(5), Duration.ofMinutes(10)));
        try (S3Client admin = S3Client.builder()
                .httpClient(UrlConnectionHttpClient.create())
                .endpointOverride(endpoint)
                .region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(USER, PASSWORD)))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build()) {
            admin.createBucket(CreateBucketRequest.builder().bucket(BUCKET).build());
        }
    }

    @AfterAll
    void stopMinio() {
        if (provider != null) provider.close();
        if (minio != null) minio.stop();
    }

    @Override
    protected ObjectStorageProvider provider() {
        return provider;
    }
}
