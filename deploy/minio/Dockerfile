FROM golang:1.24-alpine AS build
WORKDIR /src
ADD --checksum=sha256:be6d0bd3696c3a13a35f02d3a0280b64319c67918b4501c5c3d87f96d000085c https://codeload.github.com/minio/minio/tar.gz/refs/tags/RELEASE.2025-10-15T17-29-55Z /tmp/minio.tar.gz
RUN tar -xzf /tmp/minio.tar.gz --strip-components=1 \
    && CGO_ENABLED=0 go build -p 4 -trimpath -o /minio .

FROM alpine:3.20
COPY --from=build /minio /usr/bin/minio
ENTRYPOINT ["/usr/bin/minio"]
