# syntax=docker/dockerfile:1

FROM maven:3.9.16-eclipse-temurin-17 AS build
WORKDIR /app

# Resolve dependencies first so this layer is cached until pom.xml changes.
COPY pom.xml .
RUN mvn -B --no-transfer-progress -DskipTests dependency:go-offline

COPY src ./src
RUN mvn -B --no-transfer-progress -DskipTests package

# Test-only stage: run the JUnit suite inside the container.
FROM build AS test
ENTRYPOINT ["mvn", "-B", "--no-transfer-progress", "test"]

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app

RUN addgroup -S app && adduser -S -G app app

COPY --from=build /app/target/server-0.0.1-SNAPSHOT.jar /app/app.jar

USER app
EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
