# MinIO integration-test fixture

Both S3 integration suites build this Dockerfile through `MinioTestContainer`.
The upstream source is pinned to commit
`16f8cf1c52f0a77eeb8f7565aaf7f7df12454583`, the commit behind
`RELEASE.2024-12-18T13-15-44Z`. The original MinIO version and S3 assertions are
preserved. This container is only a test fixture, not a deployment image.

MinIO's [upstream README](https://github.com/minio/minio/blob/7aac2a2c5b7c882e68c1ce017d8256be2feea27f/README.md#source-only-distribution)
describes source-only distribution. Building the pinned source avoids depending
on the continued availability and registry permissions of an old image tag.

The first test run needs Docker with Linux containers, access to Docker Hub's
official Go and Debian base images, GitHub, and the Go module proxy/checksum
service. It compiles MinIO from upstream source, which takes longer than pulling
a ready-made image. Subsequent runs reuse Docker's build cache. The two suites
share the built image, but each starts its own container and bucket.

From the backend root, run:

```sh
mvn -B --no-transfer-progress -pl euframe-storage-adapter -am clean test
```

Check the Surefire reports for both `S3CompatibleStorageProviderTest` and
`S3CompatibleStorageProviderContractTest`: they must contain executed tests.
Their existing Docker-availability assumptions abort setup without running the
tests when Docker is unavailable; a successful Maven exit alone is insufficient.

Full project acceptance still requires `mvn -B clean verify` and the GitHub
`quality` workflow to pass.
