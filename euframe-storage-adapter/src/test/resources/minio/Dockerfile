# Test fixture only. Preserve RELEASE.2024-12-18T13-15-44Z by its upstream commit.
# Community MinIO is source-only; do not depend on its former image registries.
FROM golang:1.23.4-bookworm AS build

WORKDIR /src/minio
RUN git init . \
    && git remote add origin https://github.com/minio/minio.git \
    && git fetch --depth=1 origin 16f8cf1c52f0a77eeb8f7565aaf7f7df12454583 \
    && git checkout --detach FETCH_HEAD \
    && test "$(git rev-parse HEAD)" = "16f8cf1c52f0a77eeb8f7565aaf7f7df12454583"
RUN CGO_ENABLED=0 go build -mod=readonly -trimpath -tags kqueue -ldflags="-s -w" -o /out/minio .

FROM debian:bookworm-slim

COPY --from=build /out/minio /usr/local/bin/minio
COPY --from=build /etc/ssl/certs/ca-certificates.crt /etc/ssl/certs/ca-certificates.crt
COPY --from=build /src/minio/LICENSE /licenses/LICENSE
COPY --from=build /src/minio/CREDITS /licenses/CREDITS

EXPOSE 9000 9001
ENTRYPOINT ["/usr/local/bin/minio"]
