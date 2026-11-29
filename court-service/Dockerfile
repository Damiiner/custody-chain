# syntax=docker/dockerfile:1
# Multi-stage Dockerfile for court-service (template by P5, adapted by the service owner).
# Build context is the repository root (see docker-compose.yml), so contracts/ is available.

# ---- Stage 1: Maven build ----
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build

# Poms first: the dependency layer is rebuilt only when a pom changes.
COPY pom.xml .
COPY api-gateway/pom.xml api-gateway/
COPY court-service/pom.xml court-service/
COPY evidence-service/pom.xml evidence-service/
COPY integrity-service/pom.xml integrity-service/
COPY orchestrator-service/pom.xml orchestrator-service/
COPY ledger-service/pom.xml ledger-service/
COPY contracts contracts
RUN mvn -B -q -pl court-service -am dependency:go-offline

# Sources last. Tests are not run in the image build (they run in CI: mvn verify).
COPY court-service/src court-service/src
RUN mvn -B -q -pl court-service -am package -DskipTests

# ---- Stage 2: runtime ----
FROM eclipse-temurin:17-jre-alpine
RUN addgroup -S sealed && adduser -S sealed -G sealed
WORKDIR /app
COPY --from=build /build/court-service/target/court-service.jar app.jar
USER sealed
EXPOSE 8081
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
