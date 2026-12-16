# syntax=docker/dockerfile:1

# jOOQ code generation introspects a live PostgreSQL schema at compile time
# (see build.gradle.kts -> jooq.configuration.jdbc), so the builder stage boots
# a throwaway PostgreSQL, applies the Flyway migrations and only then compiles.
FROM eclipse-temurin:25-jdk AS builder

RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends postgresql \
 && rm -rf /var/lib/apt/lists/*

WORKDIR /src
COPY . .

RUN set -eux; \
    chmod +x gradlew; \
    service postgresql start; \
    for i in $(seq 1 30); do pg_isready -h 127.0.0.1 -q && break; sleep 1; done; \
    su postgres -c "psql -v ON_ERROR_STOP=1 -q -c \"CREATE ROLE exchange LOGIN PASSWORD 'exchange' SUPERUSER\""; \
    su postgres -c "createdb -O exchange exchange"; \
    for f in $(ls src/main/resources/db/migration/V*.sql | sort -V); do \
      PGPASSWORD=exchange psql -v ON_ERROR_STOP=1 -q -h 127.0.0.1 -U exchange -d exchange -f "$f"; \
    done; \
    ./gradlew build -x test --no-daemon

FROM eclipse-temurin:25-jre AS runtime

RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends curl \
 && rm -rf /var/lib/apt/lists/* \
 && groupadd --system app && useradd --system --gid app app

WORKDIR /app
COPY --from=builder /src/build/libs/exchange-service.jar /app/exchange-service.jar

USER app
EXPOSE 8081
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/exchange-service.jar"]
