# MinIO integration-test fixture

The S3 suites test a real MinIO server. The stable source release, immutable source commit and Go builder image are maintained in `infrastructure/local-development/middleware-images.properties`, alongside the PostgreSQL, Redis and RabbitMQ baseline.

MinIO's latest published stable release checked on 2026-11-26 is `RELEASE.2025-10-15T17-29-55Z` ([upstream release](https://github.com/minio/minio/releases/tag/RELEASE.2025-10-15T17-29-55Z)). Upstream distributes this release as source. The fixture builds the pinned commit with a pinned Go image and copies only the static server, CA certificates and license notices into a `scratch` runtime image. It is a test fixture, not a production deployment.

`MinioTestContainer` derives the local image tag from the Dockerfile, source commit, release and builder digest. It checks for that image before building, including across separate Maven invocations. The suites share the image and use separate disposable containers and buckets. The completed runtime image is retained so that removing builder images and build cache does not make the next test run compile again.

A cold build needs Docker with Linux containers and network access to Docker Hub, Alpine packages, GitHub and the Go module proxy/checksum service. Build output and downloaded modules may occupy temporary disk space. Once the S3 suites pass, obsolete fixture images and unused builder cache can be removed; retain the current `euframe_next/minio-integration` image.

From the backend root:

```sh
mvn -B --no-transfer-progress -pl euframe-storage-adapter -am clean test
```

Inspect Surefire reports for both `S3CompatibleStorageProviderTest` and `S3CompatibleStorageProviderContractTest`. Docker-unavailable assumptions can skip setup, so a successful Maven exit alone does not prove that S3 requests ran. Repeat the suites after clearing only builder cache to verify reuse of the retained runtime image. Full project acceptance requires `mvn -B clean verify` and the CI quality checks.
