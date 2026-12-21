FROM maven:3.9.12-eclipse-temurin-21 AS build
WORKDIR /workspace

COPY pom.xml .
RUN mvn -B dependency:go-offline

COPY src ./src
RUN mvn -B package

FROM eclipse-temurin:21-jre-alpine
RUN apk add --no-cache curl \
    && addgroup -S visitlog \
    && adduser -S -G visitlog visitlog \
    && mkdir -p /data/photos \
    && chown visitlog:visitlog /data/photos
WORKDIR /app
COPY --from=build --chown=visitlog:visitlog /workspace/target/visitlog-api.jar ./visitlog-api.jar
USER visitlog

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/visitlog-api.jar"]
