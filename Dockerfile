# ==============================================================================
# ResourceHub — Dockerfile Multi-Stage Inmutable (ADR-006, ADR-010)
# ==============================================================================
# Empaqueta y ejecuta el runtime Spring Boot 4.2 del monolito modular XF
# (`app-modulith-runtime`: COMP-GW + MOD-01..MOD-08 + Swagger/OpenAPI) sobre
# Eclipse Temurin Java 21 LTS sin privilegios de root.
# ==============================================================================

FROM eclipse-temurin:21.0.5_11-jdk-alpine AS builder
WORKDIR /workspace
COPY pom.xml mvnw ./
COPY .mvn .mvn
COPY config config
COPY contracts contracts
COPY modules modules
RUN ./mvnw -B package -DskipTests

FROM eclipse-temurin:21.0.5_11-jre-alpine AS runtime
RUN addgroup -S resourcehub && adduser -S resourcehub -G resourcehub
USER resourcehub:resourcehub
WORKDIR /app

ENV TZ=UTC \
    JAVA_OPTS="-XX:MaxRAMPercentage=75.0 -Dfile.encoding=UTF-8 -Duser.timezone=UTC" \
    SPRING_PROFILES_ACTIVE="api,jobs,consumers"

COPY --from=builder --chown=resourcehub:resourcehub \
    /workspace/modules/app-modulith-runtime/target/app-modulith-runtime-*-exec.jar /app/app.jar
COPY --chown=resourcehub:resourcehub contracts/openapi/resourcehub-api-v1.yaml /app/contracts/openapi/resourcehub-api-v1.yaml
COPY --chown=resourcehub:resourcehub db/migration /app/db/migration

EXPOSE 8080

HEALTHCHECK --interval=10s --timeout=5s --start-period=25s --retries=6 \
    CMD wget -qO- http://127.0.0.1:8080/actuator/health || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
