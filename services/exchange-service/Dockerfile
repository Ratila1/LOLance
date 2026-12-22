# syntax=docker/dockerfile:1.7

FROM gradle:9.5.1-jdk25-alpine AS builder

USER root
ENV GRADLE_USER_HOME=/gradle-cache

RUN apk add --no-cache postgresql17 postgresql17-client

WORKDIR /src
COPY . .

# Composite build: exchange-service includes ../../contracts (see settings.gradle.kts)
WORKDIR /src/services/exchange-service

RUN --mount=type=cache,target=/gradle-cache,sharing=locked \
    --mount=type=cache,target=/src/.gradle,sharing=locked \
    set -eu; \
    mkdir -p /tmp/pgdata /tmp/pg-run; \
    chown -R postgres:postgres /tmp/pgdata /tmp/pg-run; \
    su postgres -s /bin/sh -c "initdb -D /tmp/pgdata --auth=trust --username=postgres >/dev/null"; \
    su postgres -s /bin/sh -c "pg_ctl -D /tmp/pgdata -l /tmp/pg.log -o '-h 127.0.0.1 -p 5432 -k /tmp/pg-run' start"; \
    pg_ready=0; \
    for i in $(seq 1 60); do \
        if pg_isready -h 127.0.0.1 -p 5432 -q; then pg_ready=1; break; fi; \
        sleep 1; \
    done; \
    test "$pg_ready" -eq 1; \
    su postgres -s /bin/sh -c "psql -v ON_ERROR_STOP=1 -q -h 127.0.0.1 -U postgres -d postgres -c \"CREATE ROLE exchange LOGIN PASSWORD 'exchange' SUPERUSER\""; \
    su postgres -s /bin/sh -c "createdb -h 127.0.0.1 -U postgres -O exchange exchange"; \
    for f in $(ls src/main/resources/db/migration/V*.sql | sort -V); do \
        PGPASSWORD=exchange psql -v ON_ERROR_STOP=1 -q -h 127.0.0.1 -U exchange -d exchange -f "$f"; \
    done; \
    gradle --no-daemon --console=plain bootJar; \
    test -s build/libs/exchange-service.jar; \
    cp build/libs/exchange-service.jar /src/exchange-service.jar; \
    "${JAVA_HOME}/bin/java" -Djarmode=tools -jar /src/exchange-service.jar extract --layers --destination /src/extracted; \
    test -s /src/extracted/application/exchange-service.jar; \
    "${JAVA_HOME}/bin/jlink" \
        --add-modules java.base,java.compiler,java.desktop,java.instrument,java.logging,java.management,java.naming,java.net.http,java.prefs,java.scripting,java.security.jgss,java.security.sasl,java.sql,java.xml,jdk.crypto.ec,jdk.jfr,jdk.management,jdk.net,jdk.unsupported,jdk.zipfs \
        --strip-debug \
        --no-header-files \
        --no-man-pages \
        --compress=zip-9 \
        --output /src/jre; \
    test -x /src/jre/bin/java

FROM alpine:3.22 AS runtime

RUN addgroup -g 10001 -S app \
 && adduser -u 10001 -S -G app app \
 && mkdir -p /app \
 && chown 10001:10001 /app

WORKDIR /app

COPY --from=builder --chown=10001:10001 /src/jre/ /opt/java/openjdk/
COPY --from=builder --chown=10001:10001 /src/extracted/dependencies/ ./
COPY --from=builder --chown=10001:10001 /src/extracted/spring-boot-loader/ ./
COPY --from=builder --chown=10001:10001 /src/extracted/snapshot-dependencies/ ./
COPY --from=builder --chown=10001:10001 /src/extracted/application/ ./

ENV JAVA_HOME=/opt/java/openjdk \
    PATH="/opt/java/openjdk/bin:${PATH}" \
    SERVER_PORT=8081

USER app

EXPOSE 8081

HEALTHCHECK --interval=10s --timeout=5s --start-period=60s --retries=30 \
    CMD wget -q -O /dev/null "http://127.0.0.1:${SERVER_PORT:-8081}/actuator/health" || exit 1

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:InitialRAMPercentage=50", "-XX:+ExitOnOutOfMemoryError", "-XX:+UseG1GC", "-jar", "/app/exchange-service.jar"]
