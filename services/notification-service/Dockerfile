FROM eclipse-temurin:25-jdk-alpine AS builder
WORKDIR /app
COPY gradlew .
COPY gradle gradle
COPY settings.gradle.kts .
COPY build.gradle.kts .
COPY gradle.properties .
COPY contracts contracts
COPY libs libs
COPY services/graphql-bff services/graphql-bff
COPY services/hype-news services/hype-news
COPY services/market-data-service services/market-data-service
COPY services/crowd-simulator services/crowd-simulator
COPY services/notification-service services/notification-service
RUN ./gradlew :services:notification-service:bootJar --no-daemon

FROM eclipse-temurin:25-jre-alpine
WORKDIR /app
RUN addgroup -g 1000 -S lolance && adduser -u 1000 -S lolance -G lolance
COPY --from=builder /app/services/notification-service/build/libs/*.jar app.jar
USER lolance
EXPOSE 8084
ENTRYPOINT ["java", "-jar", "app.jar"]