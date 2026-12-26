# Spring app. Build from the repository root (the jar includes contract/):
#   docker build -f app/Dockerfile .
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY app/pom.xml app/pom.xml
RUN mvn --batch-mode --no-transfer-progress -f app/pom.xml dependency:go-offline
COPY contract/ contract/
COPY app/src/ app/src/
# Tests run in CI, not here.
RUN mvn --batch-mode --no-transfer-progress -f app/pom.xml package -Dmaven.test.skip=true \
 && java -Djarmode=tools -jar app/target/scaleit-*.jar extract --destination /build/out \
 && mv /build/out/scaleit-*.jar /build/out/app.jar

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 scaleit
WORKDIR /srv/app
# Libraries first: they change rarely, so this layer is usually cached.
COPY --from=build /build/out/lib/ lib/
COPY --from=build /build/out/app.jar app.jar
USER scaleit

# Sized for a 512 MB instance: heap 256 MB, the rest for metaspace, code cache, threads and buffers.
# parallelism=4: a small host shows the JVM one CPU, which would mean one carrier thread for all virtual threads,
# so a single password check (pure CPU work) would stop every other request until it is done.
ENV JAVA_TOOL_OPTIONS="-Xms64m -Xmx256m -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=64m -XX:MaxDirectMemorySize=32m -Xss512k -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError -Djdk.virtualThreadScheduler.parallelism=4"

# Safe defaults for a public deployment. The host sets PORT.
# DB_STARTUP_RETRY_MS: a sleeping database may need a few seconds, so connecting at startup is retried for a minute.
ENV SERVER_ADDRESS=0.0.0.0 \
    SESSION_COOKIE_SECURE=true \
    AUTH_ENABLED=true \
    GRADING_DAILY_LIMIT=50 \
    GRADING_DAILY_LIMIT_PER_USER=10 \
    SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=5 \
    DB_STARTUP_RETRY_MS=60000 \
    MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE=health \
    MANAGEMENT_ENDPOINT_HEALTH_SHOW_DETAILS=never
EXPOSE 8080
CMD ["java", "-jar", "app.jar"]
