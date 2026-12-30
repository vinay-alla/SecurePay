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
# Libraries next to the jar instead of inside it: faster to load, and needed for the class archive below.
RUN java -Djarmode=tools -jar target/securepay-backend-*.jar extract --destination /app/run && mv /app/run/securepay-backend-*.jar /app/run/app.jar

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system securepay
COPY --from=backend /app/run ./
COPY --from=frontend /ui/dist ./static
# Sized for a 512 MB instance: heap capped at 60% of the container, small thread stacks, serial GC.
# TieredStopAtLevel=1 keeps the quick compiler only: on a fraction of a CPU the optimising one costs more than it gains.
ENV SECUREPAY_STATIC_DIR=/app/static \
    SPRING_PROFILES_ACTIVE=postgres \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+UseSerialGC -Xss512k -XX:MaxMetaspaceSize=160m -XX:TieredStopAtLevel=1"
# The free plan stops the app when idle, so every first visit waits for a start. This run on a throwaway H2 database
# stops before serving and saves the loaded classes; with both settings a start takes about a fifth of the CPU time.
# It has to run here, with the same Java, options and paths as the real start. If the archive ever does not match, Java
# ignores it and starts the slow way (CI checks that it is used).
RUN SPRING_PROFILES_ACTIVE=dev SECUREPAY_DB_FILE=/tmp/warmup/db \
    java -XX:ArchiveClassesAtExit=app.jsa -Dspring.context.exit=onRefresh -jar app.jar > /tmp/warmup.log 2>&1 \
    || (tail -50 /tmp/warmup.log; exit 1); test -s app.jsa && rm -rf /tmp/warmup*
USER securepay
EXPOSE 8080
ENTRYPOINT ["java", "-XX:SharedArchiveFile=/app/app.jsa", "-jar", "app.jar"]
