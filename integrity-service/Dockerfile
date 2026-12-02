# syntax=docker/dockerfile:1
# Multi-stage Dockerfile for integrity-service (from the SEALED template).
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
RUN mvn -B -q -pl integrity-service -am dependency:go-offline

COPY integrity-service/src integrity-service/src
RUN mvn -B -q -pl integrity-service -am package -DskipTests

# ---- Stage 2: runtime ----
FROM eclipse-temurin:17-jre-alpine
RUN addgroup -S sealed && adduser -S sealed -G sealed \
    && mkdir -p /data \
    && chown sealed:sealed /data
WORKDIR /app
COPY --from=build /build/integrity-service/target/integrity-service.jar app.jar
USER sealed
# Volume integrity-data is mounted on /data (owned by the non-root user, copied on first use)
ENV INTEGRITY_DATA_DIR=/data
VOLUME /data
# 9090: gRPC (published for grpcurl), 8085: Actuator (internal)
EXPOSE 9090 8085
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
