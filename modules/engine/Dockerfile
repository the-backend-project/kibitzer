# Builds the engine service of kibitzer as a native executable from the jars that Maven built, and packages it with
# Stockfish in an image from scratch. Build the jars first, as Maven gets the backend libraries from GitHub Packages with
# your token (see the README), then the image from the repository root:
#
#   mvn package -DskipTests
#   docker build -f modules/engine/Dockerfile -t kibitzer-engine .

# GraalVM Community 25 (multi-arch index digest), the Java version the backend libraries target.
FROM ghcr.io/graalvm/native-image-community:25i5-25.0.5.0.3-ol10@sha256:2800b5bd11cbb9bf11c92591d05ea37d9a735522bdc0e86827302d998843ad79 AS build

WORKDIR /src
COPY modules/engine/target/kibitzer-engine.jar modules/engine/target/
COPY modules/engine/target/lib modules/engine/target/lib

# NATIVE_IMAGE_OPTS passes extra options to native-image. The build of CI sets it to -Ob (quick build mode), which
# builds faster but optimizes less, as it only checks that the image runs. A release leaves it empty.
ARG NATIVE_IMAGE_OPTS=

# As the API: everything but glibc is linked statically, and glibc and the dynamic loader are copied into the image.
RUN mkdir -p /rootfs \
 && native-image \
      ${NATIVE_IMAGE_OPTS} \
      --static-nolibc \
      -march=compatibility \
      -o /rootfs/kibitzer-engine \
      -jar modules/engine/target/kibitzer-engine.jar \
 && ldd /rootfs/kibitzer-engine | grep -o '/[^ ]*' | xargs -I{} cp --parents -L {} /rootfs \
 && mkdir -m 1777 /rootfs/tmp

# Stockfish 19, verified by the SHA-256 digests GitHub gives of the release assets. The universal executable picks the
# fastest code the CPU supports when it starts. It is linked dynamically, so its libraries are copied into the image as
# well.
FROM ghcr.io/graalvm/native-image-community:25i5-25.0.5.0.3-ol10@sha256:2800b5bd11cbb9bf11c92591d05ea37d9a735522bdc0e86827302d998843ad79 AS stockfish
ARG TARGETARCH
ARG STOCKFISH_VERSION=19
ARG STOCKFISH_SHA256_AMD64=9defc0d4e55d49c65a6d042f3e571a39fcea499ade6dbe741b53b8c65e03611f
ARG STOCKFISH_SHA256_ARM64=fe26cfd1d9db4c8af3d21e24d9ff34cacb31c1f940085a7583da11796f2bac01
COPY --from=build /rootfs /rootfs
RUN case "${TARGETARCH}" in \
      amd64) arch=x86-64; sha256=${STOCKFISH_SHA256_AMD64} ;; \
      arm64) arch=arm64; sha256=${STOCKFISH_SHA256_ARM64} ;; \
      *) echo "No Stockfish for ${TARGETARCH}"; exit 1 ;; \
    esac \
 && curl -fsSL -o /tmp/stockfish.tar.gz https://github.com/official-stockfish/Stockfish/releases/download/sf_${STOCKFISH_VERSION}/stockfish-linux-${arch}-universal.tar.gz \
 && echo "${sha256}  /tmp/stockfish.tar.gz" | sha256sum -c - \
 && tar -xzf /tmp/stockfish.tar.gz -C /tmp stockfish/stockfish-linux-${arch}-universal stockfish/Copying.txt \
 && install -m 755 /tmp/stockfish/stockfish-linux-${arch}-universal /rootfs/stockfish \
 && mkdir -p /rootfs/licenses && cp /tmp/stockfish/Copying.txt /rootfs/licenses/stockfish.txt \
 && rm -rf /tmp/stockfish /tmp/stockfish.tar.gz \
 && if ldd /rootfs/stockfish | grep -q 'not found'; then ldd /rootfs/stockfish; exit 1; fi \
 && ldd /rootfs/stockfish | grep -o '/[^ ]*' | xargs -I{} cp --parents -L {} /rootfs

# Stockfish is made to run with the dynamic loader and C library of the image, as the engine service does, also where
# the image isn't run as a container. deploy-azure runs the file system of the image from a directory of the Functions
# host, with the image's loader, which then only the engine service is started with: Stockfish, started by the engine
# service, would get the loader and C library of the host by the absolute path of its interpreter, which may be too old
# for it. So its interpreter is the image's loader by a path relative to the working directory, which is the root of
# the image both in a container and in Azure, and it finds its libraries in the image, next to it. The check runs it on
# Debian, with the loader and libraries of the image.
FROM debian:trixie-slim@sha256:faa19aad47c2bab02ff384beff2e98af8a452d6a089015a639b502e123d48979 AS package
ARG STOCKFISH_VERSION=19
RUN apt-get update && apt-get install -y --no-install-recommends patchelf && rm -rf /var/lib/apt/lists/*
COPY --from=stockfish /rootfs /rootfs
RUN cd /rootfs \
 && interpreter=$(patchelf --print-interpreter stockfish) \
 && rpath=$(find . -type f -name '*.so*' -printf '%h\n' | sort -u | sed 's|^\.|$ORIGIN|' | paste -sd:) \
 && patchelf --set-interpreter "${interpreter#/}" --set-rpath "$rpath" stockfish \
 && echo uci | ./stockfish | grep "id name Stockfish ${STOCKFISH_VERSION}"

FROM scratch
COPY --from=package /rootfs /
# Relative to the working directory, as the interpreter of Stockfish is, so that it is found in Azure as well, where
# this ENV isn't set: the stack sets it, see the README
WORKDIR /
ENV STOCKFISH_PATH=./stockfish
USER 65532:65532
EXPOSE 8080
ENTRYPOINT ["/kibitzer-engine"]
