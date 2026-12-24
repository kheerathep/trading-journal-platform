# syntax=docker/dockerfile:1

# ---- Stage 1: Build Spring Boot Fat JAR (Java 21 + Maven) ----
FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder
WORKDIR /build

# Reduce parallel downloads and enable HTTP backoff retries for Maven 3.9 (Resolver 1.9.x)
ENV MAVEN_OPTS="-Daether.connector.basic.threads=2 -Daether.connector.http.retryHandler.count=5 -Daether.connector.http.retryHandler.interval=5000 -Daether.connector.http.retryHandler.intervalMax=30000 -Daether.connector.http.retryHandler.requestSentEnabled=true"

# Use GCS Maven Central mirror to avoid 429 rate limits on shared CI/Render IPs
COPY maven-settings.xml ./maven-settings.xml
COPY pom.xml ./
COPY src ./src

# Reuse Maven repository cache via BuildKit mount instead of a separate go-offline step
RUN --mount=type=cache,target=/root/.m2/repository \
    mvn -s /build/maven-settings.xml package -DskipTests -B

# ---- Stage 2: Minimal Non-Root JRE 21 Runtime ----
FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app

ENV TZ=UTC \
    JAVA_OPTS="-XX:MaxRAMPercentage=70.0 -XX:+ExitOnOutOfMemoryError -Duser.timezone=UTC -Duser.language=en -Duser.country=US"

RUN addgroup -S appgroup && adduser -S appuser -G appgroup

COPY --from=builder /build/target/platform-*.jar /app/app.jar
RUN chown -R appuser:appgroup /app

USER appuser

EXPOSE 8080

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
