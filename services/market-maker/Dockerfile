# syntax=docker/dockerfile:1.7

FROM gradle:9.5.1-jdk25-alpine AS builder

WORKDIR /workspace
USER root
ENV GRADLE_USER_HOME=/gradle-cache

COPY . .

RUN --mount=type=cache,target=/gradle-cache,sharing=locked \
    --mount=type=cache,target=/workspace/.gradle,sharing=locked \
    set -eu; \
    gradle --no-daemon --console=plain bootJar; \
    jar_file="$(find build/libs -maxdepth 1 -type f -name '*.jar' ! -name '*-plain.jar' | head -n 1)"; \
    test -n "$jar_file"; \
    cp "$jar_file" /workspace/market-maker.jar; \
    "${JAVA_HOME}/bin/java" -Djarmode=tools -jar /workspace/market-maker.jar extract --layers --destination /workspace/extracted; \
    test -s /workspace/extracted/application/market-maker.jar; \
    "${JAVA_HOME}/bin/jlink" \
        --add-modules java.base,java.compiler,java.desktop,java.instrument,java.logging,java.management,java.naming,java.net.http,java.prefs,java.scripting,java.security.jgss,java.security.sasl,java.sql,java.xml,jdk.crypto.ec,jdk.jfr,jdk.management,jdk.net,jdk.unsupported,jdk.zipfs \
        --strip-debug \
        --no-header-files \
        --no-man-pages \
        --compress=zip-9 \
        --output /workspace/jre; \
    test -x /workspace/jre/bin/java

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
    SERVER_PORT=8093

USER app

EXPOSE 8093

HEALTHCHECK --interval=10s --timeout=5s --start-period=30s --retries=20 \
    CMD wget -q -O /dev/null "http://127.0.0.1:${SERVER_PORT:-8093}/actuator/health/readiness" || exit 1

# G1 is named explicitly: with one CPU or under 1792 MB the JDK would silently pick Serial.
# InitialRAMPercentage matches Max so the heap does not start at 16 MB and grow under load.
ENTRYPOINT ["java", "-XX:+UseG1GC", "-XX:MaxRAMPercentage=75", "-XX:InitialRAMPercentage=50", "-XX:+ExitOnOutOfMemoryError", "-Xlog:gc:stdout", "-jar", "/app/market-maker.jar"]
