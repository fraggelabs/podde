# syntax=docker/dockerfile:1

FROM --platform=$BUILDPLATFORM golang:1.24-alpine AS builder
WORKDIR /src

COPY go.mod go.sum ./
RUN go mod download

COPY . .
ARG TARGETOS=linux
ARG TARGETARCH=amd64
RUN CGO_ENABLED=0 GOOS=$TARGETOS GOARCH=$TARGETARCH \
    go build -trimpath -ldflags="-s -w" -o /out/podde-server ./cmd/podde-server

FROM alpine:3.21
RUN apk add --no-cache ca-certificates tzdata \
    && addgroup -g 1000 podde \
    && adduser -D -u 1000 -G podde podde \
    && mkdir -p /data \
    && chown -R podde:podde /data

COPY --from=builder /out/podde-server /usr/local/bin/podde-server

ENV PODDE_PORT=7633 \
    PODDE_DATA_DIR=/data \
    PODDE_SYNC_INTERVAL=30m

EXPOSE 7633
VOLUME ["/data"]

USER podde

HEALTHCHECK --interval=30s --timeout=5s --start-period=5s --retries=3 \
    CMD wget -qO- http://127.0.0.1:7633/api/v1/health >/dev/null 2>&1 || exit 1

ENTRYPOINT ["/usr/local/bin/podde-server"]
