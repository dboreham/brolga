# Compressors that are not zlib: zopfli, libdeflate, 7-Zip and Go's. Build with the network,
# run without it (run.sh).
FROM debian:trixie-slim
RUN apt-get update \
    && apt-get install -y --no-install-recommends zopfli libdeflate-tools 7zip golang-go \
    && rm -rf /var/lib/apt/lists/*
COPY pack.go /build/pack.go
RUN cd /build && GOCACHE=/tmp/go CGO_ENABLED=0 go build -o /usr/local/bin/gopack pack.go && rm -rf /tmp/go
COPY pack.sh /usr/local/bin/pack.sh
