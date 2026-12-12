# syntax=docker/dockerfile:1
# Build context is the repository root (the parent pom and the Maven wrapper live there):
#   docker build -f booking-mcp-server/Dockerfile .

# ---- Build: JDK 21 + Maven wrapper -------------------------------------------------------
FROM eclipse-temurin:21-jdk AS build
WORKDIR /build

# Poms first, sources later: a source change does not invalidate the copied poms. The other
# module's pom is needed because the parent pom lists both modules.
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY booking-mcp-server/pom.xml booking-mcp-server/pom.xml
COPY booking-assistant/pom.xml booking-assistant/pom.xml
COPY booking-mcp-server/src booking-mcp-server/src

# Tests run in "make test" and in CI (they need Docker for Testcontainers, which a build step
# does not have), so the image build skips them. The cache mount keeps downloaded jars between builds.
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw --batch-mode -pl booking-mcp-server -am package -DskipTests

# Split the fat jar into layers: libraries (change rarely) and our classes (change often).
# A rebuild then only ships the small "application" layer.
RUN java -Djarmode=tools -jar booking-mcp-server/target/booking-mcp-server-*.jar extract --layers --destination /build/layers \
    && mv /build/layers/application/booking-mcp-server-*.jar /build/layers/application/app.jar

# ---- Run: JRE 21 only --------------------------------------------------------------------
FROM eclipse-temurin:21-jre
RUN groupadd --system app && useradd --system --gid app --no-create-home app
WORKDIR /app

COPY --from=build --chown=app:app /build/layers/dependencies/ ./
COPY --from=build --chown=app:app /build/layers/spring-boot-loader/ ./
COPY --from=build --chown=app:app /build/layers/snapshot-dependencies/ ./
COPY --from=build --chown=app:app /build/layers/application/ ./

USER app
EXPOSE 8081

# curl is part of the eclipse-temurin image. PORT is set by some platforms (Railway), so the
# check follows it. start-period covers JVM start, Flyway migrations and start-up ingestion.
HEALTHCHECK --interval=10s --timeout=3s --start-period=60s --retries=6 \
    CMD curl -fsS http://localhost:${PORT:-8081}/actuator/health || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
