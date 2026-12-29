# All-in-one image for hosting (Render, Fly.io): the React app is built and served by Spring Boot, so the UI and
# the API share one origin and one free web service. Local development still uses docker-compose.yml.
# The ML service is deployed separately from ml-service/Dockerfile (see render.yaml).

FROM node:22-alpine AS frontend
WORKDIR /ui
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

FROM maven:3.9-eclipse-temurin-21 AS backend
WORKDIR /app
# Shared build servers are sometimes refused by Maven Central (HTTP 429), so the mirror comes first and Central second.
COPY backend/.mvn/maven.config backend/.mvn/mirror.xml .mvn/
COPY backend/pom.xml .
# Not go-offline: it ignores the exclusions in pom.xml and fails on a snapshot in Yubico's open version ranges.
RUN mvn -B -q -s .mvn/mirror.xml dependency:resolve dependency:resolve-plugins || mvn -B -q dependency:resolve dependency:resolve-plugins
COPY backend/src ./src
RUN mvn -B -q -s .mvn/mirror.xml package -DskipTests || mvn -B -q package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system securepay
COPY --from=backend /app/target/securepay-backend-*.jar app.jar
COPY --from=frontend /ui/dist ./static
USER securepay
# Sized for a 512 MB instance: heap capped at 60% of the container, small thread stacks, serial GC.
ENV SECUREPAY_STATIC_DIR=/app/static \
    SPRING_PROFILES_ACTIVE=postgres \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+UseSerialGC -Xss512k -XX:MaxMetaspaceSize=160m"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
