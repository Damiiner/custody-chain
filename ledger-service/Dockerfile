# syntax=docker/dockerfile:1
# Multi-stage Dockerfile for ledger-service (from the SEALED template).
# Build context is the repository root (see docker-compose.yml).

# ---- Stage 1: Maven build ----
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build

COPY pom.xml .
COPY api-gateway/pom.xml api-gateway/
COPY court-service/pom.xml court-service/
COPY evidence-service/pom.xml evidence-service/
COPY integrity-service/pom.xml integrity-service/
COPY orchestrator-service/pom.xml orchestrator-service/
COPY ledger-service/pom.xml ledger-service/
COPY contracts contracts
RUN mvn -B -q -pl ledger-service -am dependency:go-offline

COPY ledger-service/src ledger-service/src
RUN mvn -B -q -pl ledger-service -am package -DskipTests

# ---- Stage 2: runtime ----
FROM eclipse-temurin:17-jre-alpine
RUN addgroup -S sealed && adduser -S sealed -G sealed
WORKDIR /app
COPY --from=build /build/ledger-service/target/ledger-service.jar app.jar
USER sealed
EXPOSE 8084
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
