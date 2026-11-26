package com.eypasoft.euframe.objectstorage.s3;

import com.eypasoft.euframe.testsupport.MiddlewareImages;
import com.github.dockerjava.api.exception.NotFoundException;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.MinIOContainer;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Reuses a local image identified by its source, toolchain and Dockerfile content. */
final class MinioTestContainer {
    private static DockerImageName cachedImage;

    private MinioTestContainer() { }

    static MinIOContainer create() {
        return new MinIOContainer(image()).withImagePullPolicy(ignored -> false);
    }

    private static synchronized DockerImageName image() {
        if (cachedImage != null) return cachedImage;
        String name = "euframe_next/minio-integration:" + fingerprint();
        try {
            DockerClientFactory.instance().client().inspectImageCmd(name).exec();
        } catch (NotFoundException missing) {
            new ImageFromDockerfile(name, false)
                    .withFileFromClasspath("Dockerfile", "minio/Dockerfile")
                    .withBuildArg("MINIO_BUILD_IMAGE", MiddlewareImages.MINIO_BUILD_IMAGE)
                    .withBuildArg("MINIO_COMMIT", MiddlewareImages.MINIO_COMMIT)
                    .withBuildArg("MINIO_RELEASE", MiddlewareImages.MINIO_RELEASE)
                    .get();
        }
        cachedImage = DockerImageName.parse(name).asCompatibleSubstituteFor("minio/minio");
        return cachedImage;
    }

    private static String fingerprint() {
        try (var input = MinioTestContainer.class.getResourceAsStream("/minio/Dockerfile")) {
            if (input == null) throw new IllegalStateException("Missing MinIO test Dockerfile");
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(input.readAllBytes());
            digest.update(("\n" + MiddlewareImages.MINIO_BUILD_IMAGE + "\n" + MiddlewareImages.MINIO_COMMIT
                    + "\n" + MiddlewareImages.MINIO_RELEASE).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest()).substring(0, 24);
        } catch (IOException | NoSuchAlgorithmException failure) {
            throw new IllegalStateException("Cannot identify the MinIO test image", failure);
        }
    }
}
