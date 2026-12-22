# syntax=docker/dockerfile:1.7

FROM gradle:9.5.1-jdk25-alpine AS builder

WORKDIR /workspace
USER root
ENV GRADLE_USER_HOME=/gradle-cache

COPY . .

RUN --mount=type=cache,target=/gradle-cache,sharing=locked \
    --mount=type=cache,target=/workspace/.gradle,sharing=locked \
    set -eu; \
    gradle --no-daemon --console=plain :market-data-service:bootJar; \
    jar_file="$(find services/market-data-service/build/libs -maxdepth 1 -type f -name '*.jar' ! -name '*-plain.jar' | head -n 1)"; \
    test -n "$jar_file"; \
    cp "$jar_file" /workspace/market-data-service.jar; \
    test -s /workspace/market-data-service.jar; \
    "${JAVA_HOME}/bin/java" -Djarmode=tools -jar /workspace/market-data-service.jar extract --layers --destination /workspace/extracted; \
    test -s /workspace/extracted/application/market-data-service.jar; \
    "${JAVA_HOME}/bin/jlink" \
        --add-modules java.base,java.compiler,java.desktop,java.instrument,java.logging,java.management,java.naming,java.net.http,java.prefs,java.scripting,java.security.jgss,java.security.sasl,java.sql,java.xml,jdk.crypto.ec,jdk.jfr,jdk.management,jdk.net,jdk.unsupported,jdk.zipfs \
        --strip-debug \
        --no-header-files \
        --no-man-pages \
        --compress=zip-9 \
        --output /workspace/jre; \
    test -x /workspace/jre/bin/java; \
    /workspace/jre/bin/java -version

FROM alpine:3.22 AS runtime

RUN addgroup -g 10001 -S app \
 && adduser -u 10001 -S -G app app \
 && mkdir -p /app \
 && chown 10001:10001 /app

WORKDIR /app

COPY --from=builder --chown=10001:10001 /workspace/jre/ /opt/java/openjdk/
COPY --from=builder --chown=10001:10001 /workspace/extracted/dependencies/ ./
COPY --from=builder --chown=10001:10001 /workspace/extracted/spring-boot-loader/ ./
COPY --from=builder --chown=10001:10001 /workspace/extracted/snapshot-dependencies/ ./
COPY --from=builder --chown=10001:10001 /workspace/extracted/application/ ./

ENV JAVA_HOME=/opt/java/openjdk \
    PATH="/opt/java/openjdk/bin:${PATH}" \
    SERVER_PORT=8083

USER app

EXPOSE 8083

HEALTHCHECK --interval=10s --timeout=5s --start-period=30s --retries=20 \
    CMD wget -q -O /dev/null "http://127.0.0.1:${SERVER_PORT:-8083}/actuator/health/readiness" || exit 1

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:InitialRAMPercentage=50", "-XX:+ExitOnOutOfMemoryError", "-XX:+UseG1GC", "-jar", "/app/market-data-service.jar"]
