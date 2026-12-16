FROM gradle:9.5.1-jdk25 AS build
WORKDIR /home/gradle/src
COPY --chown=gradle:gradle build.gradle.kts ./
COPY --chown=gradle:gradle src ./src
RUN gradle --no-daemon bootJar -x test

FROM eclipse-temurin:25-jre-alpine AS layers
WORKDIR /builder
COPY --from=build /home/gradle/src/build/libs/market-data-service.jar application.jar
RUN java -Djarmode=tools -jar application.jar extract --layers --destination extracted

FROM eclipse-temurin:25-jre-alpine
RUN addgroup -S app && adduser -S -G app app
WORKDIR /app
COPY --from=layers /builder/extracted/dependencies/ ./
COPY --from=layers /builder/extracted/spring-boot-loader/ ./
COPY --from=layers /builder/extracted/snapshot-dependencies/ ./
COPY --from=layers /builder/extracted/application/ ./
USER app
EXPOSE 8083
ENTRYPOINT ["java", "-jar", "application.jar"]
