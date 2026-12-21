# Builds the API of kibitzer as a native executable from the jars that Maven built, and packages it in an image from
# scratch. Build the jars first, as Maven gets the backend libraries from GitHub Packages with your token (see the
# README), then the image from the repository root:
#
#   mvn package -DskipTests
#   docker build -f modules/api/Dockerfile -t kibitzer-api .

# GraalVM Community 25 (multi-arch index digest), the Java version the backend libraries target.
FROM ghcr.io/graalvm/native-image-community:25i5-25.0.5.0.3-ol10@sha256:2800b5bd11cbb9bf11c92591d05ea37d9a735522bdc0e86827302d998843ad79 AS build

WORKDIR /src
COPY modules/api/target/kibitzer-api.jar modules/api/target/
COPY modules/api/target/lib modules/api/target/lib

# NATIVE_IMAGE_OPTS passes extra options to native-image. The build of CI sets it to -Ob (quick build mode), which
# builds faster but optimizes less, as it only checks that the image runs. A release leaves it empty.
ARG NATIVE_IMAGE_OPTS=

# --static-nolibc links everything but glibc statically, which works on both amd64 and arm64 (fully static musl
# builds are only available for amd64). glibc and the dynamic loader are therefore copied into the image below.
# Native executables run their shutdown hooks on SIGTERM, also when running as PID 1.
RUN mkdir -p /rootfs \
 && native-image \
      ${NATIVE_IMAGE_OPTS} \
      --static-nolibc \
      -march=compatibility \
      -o /rootfs/kibitzer-api \
      -jar modules/api/target/kibitzer-api.jar \
 && ldd /rootfs/kibitzer-api | grep -o '/[^ ]*' | xargs -I{} cp --parents -L {} /rootfs \
 && mkdir -m 1777 /rootfs/tmp

FROM scratch
COPY --from=build /rootfs /
USER 65532:65532
EXPOSE 8080
ENTRYPOINT ["/kibitzer-api"]
