FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /app
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -q dependency:go-offline
COPY src src
RUN ./mvnw -q package -DskipTests

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
# Packages from the base image with HIGH CVEs already fixed upstream: libexpat (CVE-2026-77214), busybox and ssl_client (CVE-2026-140044, CVE-2026-38754, CVE-2026-124747), openssl, libcrypto3 and libssl3 (CVE-2026-107494, CVE-2026-124709), sqlite-libs (CVE-2026-119373, CVE-2026-119374, CVE-2026-119379, CVE-2026-119586, CVE-2026-154739, CVE-2026-154740). Drop each once the base image ships the fix.
RUN apk upgrade --no-cache libexpat busybox ssl_client libcrypto3 libssl3 openssl sqlite-libs \
    && apk add --no-cache 'busybox>=1.37.0-r35' 'sqlite-libs>=3.54.1-r2' && addgroup -S app && adduser -S app -G app
COPY --from=build /app/target/*.jar app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
