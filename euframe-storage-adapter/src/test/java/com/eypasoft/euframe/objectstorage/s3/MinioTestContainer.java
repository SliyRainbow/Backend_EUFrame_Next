package com.eypasoft.euframe.objectstorage.s3;

import org.testcontainers.containers.MinIOContainer;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.utility.DockerImageName;

/** Builds the pinned upstream source because MinIO no longer distributes community images. */
final class MinioTestContainer {

    private static final ImageFromDockerfile IMAGE = new ImageFromDockerfile(
            "euframe/minio-integration:16f8cf1c52f0", false)
            .withFileFromClasspath("Dockerfile", "minio/Dockerfile");

    private MinioTestContainer() {
    }

    static MinIOContainer create() {
        DockerImageName name = DockerImageName.parse(IMAGE.get()).asCompatibleSubstituteFor("minio/minio");
        // This image is built locally above; it must never be pulled from a registry.
        return new MinIOContainer(name).withImagePullPolicy(ignored -> false);
    }
}
