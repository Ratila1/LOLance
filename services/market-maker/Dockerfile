FROM gradle:9.2.1-jdk25 AS builder
WORKDIR /src
COPY --chown=gradle:gradle . .
# The wrapper pins the same Gradle version as the build image, so the build matches CI and a
# developer machine; `-x test` is safe because CI runs `check` before the image is built.
RUN sh ./gradlew --no-daemon build -x test

FROM eclipse-temurin:25-jre AS runtime
RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends curl \
 && rm -rf /var/lib/apt/lists/* \
 && groupadd --system app && useradd --system --gid app --create-home app
WORKDIR /app
COPY --from=builder /src/build/libs/market-maker.jar /app/market-maker.jar
USER app
EXPOSE 8093

# G1 is named explicitly: with one CPU or under 1792 MB the JDK would silently pick Serial.
# InitialRAMPercentage matches Max so the heap does not start at 16 MB and grow under load.
ENV JAVA_TOOL_OPTIONS="-XX:+UseG1GC -XX:MaxRAMPercentage=75 -XX:InitialRAMPercentage=75 -Xlog:gc:stdout"
ENTRYPOINT ["java", "-jar", "/app/market-maker.jar"]
