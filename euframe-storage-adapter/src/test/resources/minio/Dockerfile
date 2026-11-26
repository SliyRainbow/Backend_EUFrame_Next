ARG MINIO_BUILD_IMAGE
FROM ${MINIO_BUILD_IMAGE} AS build

ARG MINIO_COMMIT
ARG MINIO_RELEASE
RUN apk add --no-cache git ca-certificates
WORKDIR /src/minio
RUN git init . \
    && git remote add origin https://github.com/minio/minio.git \
    && git fetch --depth=1 origin "${MINIO_COMMIT}" \
    && git checkout --detach FETCH_HEAD \
    && test "$(git rev-parse HEAD)" = "${MINIO_COMMIT}"
RUN CGO_ENABLED=0 go build -mod=readonly -trimpath -tags kqueue \
    -ldflags="-s -w -X github.com/minio/minio/cmd.ReleaseTag=${MINIO_RELEASE} -X github.com/minio/minio/cmd.CommitID=${MINIO_COMMIT}" \
    -o /out/minio .

# S3 tests need only the static server, trusted certificates and upstream license notices.
FROM scratch

COPY --from=build /out/minio /usr/local/bin/minio
COPY --from=build /etc/ssl/certs/ca-certificates.crt /etc/ssl/certs/ca-certificates.crt
COPY --from=build /src/minio/LICENSE /licenses/LICENSE
COPY --from=build /src/minio/CREDITS /licenses/CREDITS

EXPOSE 9000 9001
ENTRYPOINT ["/usr/local/bin/minio"]
