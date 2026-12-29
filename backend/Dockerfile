FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
# Shared build servers are sometimes refused by Maven Central (HTTP 429), so the mirror comes first and Central second.
COPY .mvn/maven.config .mvn/mirror.xml .mvn/
COPY pom.xml .
# Not go-offline: it ignores the exclusions in pom.xml and fails on a snapshot in Yubico's open version ranges.
RUN mvn -B -q -s .mvn/mirror.xml dependency:resolve dependency:resolve-plugins || mvn -B -q dependency:resolve dependency:resolve-plugins
COPY src ./src
RUN mvn -B -q -s .mvn/mirror.xml package -DskipTests || mvn -B -q package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
# curl is used by the docker-compose health check.
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/* \
    && useradd --system securepay
USER securepay
COPY --from=build /app/target/securepay-backend-*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
