# Build context: repository root.  docker build -f server/Dockerfile .
FROM --platform=$BUILDPLATFORM eclipse-temurin:24-jdk AS build
WORKDIR /src
ENV VENUS_SERVER_ONLY=1 GRADLE_OPTS="-Dorg.gradle.daemon=false"
ARG GRADLE_JVM_ARGS="-Xmx512m -XX:MaxMetaspaceSize=512m -XX:+UseSerialGC -XX:ReservedCodeCacheSize=64m -XX:ActiveProcessorCount=1 -Dfile.encoding=UTF-8"
ARG GRADLE_MAX_WORKERS=1
ARG KOTLIN_COMPILER_EXECUTION_STRATEGY=in-process
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle gradle
COPY build-logic build-logic
COPY core/model core/model
COPY core/device core/device
COPY core/hubapi core/hubapi
COPY transport/udp transport/udp
COPY driver driver
COPY server server
RUN ./gradlew --no-daemon -q \
    -Dorg.gradle.jvmargs="$GRADLE_JVM_ARGS" \
    --max-workers="$GRADLE_MAX_WORKERS" \
    -Pkotlin.compiler.execution.strategy="$KOTLIN_COMPILER_EXECUTION_STRATEGY" \
    :server:app:installDist

FROM eclipse-temurin:25-jre-alpine
# The source commit, shown on the server page; "dev" for local builds.
ARG VENUS_VERSION=dev
ENV VENUS_VERSION=$VENUS_VERSION
RUN apk add --no-cache openssl tzdata
COPY --from=build /src/server/app/build/install/venus-local-server /app
COPY server/docker/entrypoint.sh /entrypoint.sh
COPY server/docker/legacy-tls.security /app/legacy-tls.security
# C1 only (TieredStopAtLevel=1): starts in half the time on a small CPU, so an update is over sooner.
ENV JAVA_OPTS="-Djava.security.properties=/app/legacy-tls.security -XX:+UseSerialGC -Xmx192m -XX:TieredStopAtLevel=1" \
    DATA_DIR=/data KEYSTORE=/certs/server.p12
VOLUME ["/data", "/certs"]
EXPOSE 80 443 8883 8080
ENTRYPOINT ["/entrypoint.sh"]
