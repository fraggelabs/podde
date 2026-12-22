# syntax=docker/dockerfile:1

FROM --platform=$BUILDPLATFORM golang:1.24-alpine AS builder
WORKDIR /src

COPY go.mod go.sum ./
RUN go mod download

COPY . .
ARG TARGETOS=linux
ARG TARGETARCH=amd64
RUN CGO_ENABLED=0 GOOS=$TARGETOS GOARCH=$TARGETARCH \
    go build -trimpath -ldflags="-s -w" -o /out/podde-server ./cmd/podde-server \
    && mkdir -p /out/data \
    && chown 65532:65532 /out/data

# Minimal distroless runtime: zero shell, zero package manager, runs as nonroot (UID/GID 65532)
FROM gcr.io/distroless/static-debian12:nonroot

COPY --from=builder /out/podde-server /usr/local/bin/podde-server
COPY --from=builder --chown=65532:65532 /out/data /data

ENV PODDE_PORT=7633 \
    PODDE_DATA_DIR=/data \
    PODDE_SYNC_INTERVAL=30m \
    PODDE_TRUST_PROXY=false

EXPOSE 7633
VOLUME ["/data"]

USER 65532:65532

HEALTHCHECK --interval=30s --timeout=5s --start-period=5s --retries=3 \
    CMD ["/usr/local/bin/podde-server", "-healthcheck"]

ENTRYPOINT ["/usr/local/bin/podde-server"]
