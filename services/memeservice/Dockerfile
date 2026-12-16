FROM eclipse-temurin:25-jre-alpine
WORKDIR /app
COPY build/libs/memeservice.jar app.jar
RUN mkdir -p /data/memes
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
