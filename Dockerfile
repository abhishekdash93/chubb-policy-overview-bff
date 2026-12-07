# syntax=docker/dockerfile:1

# ---- build: compile and package with the pinned Maven wrapper (same Maven as local builds) ----
FROM maven:3-eclipse-temurin-25 AS build
# Without unzip, mvnw falls back to the .tar.gz distribution, whose checksum differs from the
# pinned .zip one (distributionSha256Sum) and the build fails validation.
RUN apt-get update && apt-get install -y --no-install-recommends unzip && rm -rf /var/lib/apt/lists/*
WORKDIR /workspace
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY src/ src/
# Tests run in CI and locally with `./mvnw verify` (the ITs need Docker, which the image build has not).
# The cache mount keeps ~/.m2 between builds, so dependencies are downloaded once.
RUN --mount=type=cache,target=/root/.m2 \
    sh mvnw -B -ntp package -DskipTests \
    && cp target/policy-overview-bff-*.jar app.jar

# ---- runtime: JRE only, non-root ----
FROM eclipse-temurin:25-jre
RUN groupadd --system app && useradd --system --gid app --no-create-home --shell /usr/sbin/nologin app
WORKDIR /app
# Owned by root and read-only for the app user: the process can't modify its own code.
COPY --from=build /workspace/app.jar app.jar
USER app
EXPOSE 8080

# The image has no curl/wget: a raw HTTP request over bash's /dev/tcp checks the readiness group
# (readinessState + db). start-period covers Liquibase loading ~100k perf rows on first start.
HEALTHCHECK --interval=10s --timeout=3s --start-period=90s --retries=3 \
    CMD bash -c 'exec 3<>/dev/tcp/127.0.0.1/8080 && printf "GET /actuator/health/readiness HTTP/1.0\r\n\r\n" >&3 && head -n 1 <&3 | grep -q " 200 "'

# Container-aware JVM: heap sized from the container's memory limit (not the host's), and a
# clean exit on OOM so the orchestrator restarts the container instead of leaving it half-alive.
# Extra flags can be added at run time with JAVA_TOOL_OPTIONS.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-XX:+ExitOnOutOfMemoryError", "-jar", "/app/app.jar"]
