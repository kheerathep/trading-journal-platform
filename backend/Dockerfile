# syntax=docker/dockerfile:1

# ---- Stage 1: Build Spring Boot Fat JAR (Java 21 + Maven) ----
FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder
WORKDIR /build

# Cache Maven dependencies before copying source
COPY pom.xml ./
RUN mvn dependency:go-offline -B

COPY src ./src
RUN mvn package -DskipTests -B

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
