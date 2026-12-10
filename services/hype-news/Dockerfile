FROM eclipse-temurin:25-jre-alpine AS layers
WORKDIR /builder

ARG JAR_FILE=build/libs/hype-news.jar
COPY ${JAR_FILE} application.jar
RUN java -Djarmode=tools -jar application.jar extract --layers --destination extracted

FROM eclipse-temurin:25-jre-alpine
RUN addgroup -S app && adduser -S -G app app
WORKDIR /app

COPY --from=layers /builder/extracted/dependencies/ ./
COPY --from=layers /builder/extracted/spring-boot-loader/ ./
COPY --from=layers /builder/extracted/snapshot-dependencies/ ./
COPY --from=layers /builder/extracted/application/ ./

ENV SERVER_PORT=8092
EXPOSE 8092
USER app
ENTRYPOINT ["java", "-jar", "application.jar"]
