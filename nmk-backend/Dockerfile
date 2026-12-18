# Build from the repository root so the backend module can be copied into the image.
FROM maven:3.10.3-eclipse-temurin-27 AS build
WORKDIR /workspace
COPY nmk-backend/pom.xml ./pom.xml
COPY nmk-backend/src ./src
RUN mvn --batch-mode --no-transfer-progress -DskipTests package
FROM eclipse-temurin:27.0.1.1_4-jre-ubi10-minimal AS runtime
WORKDIR /app
RUN mkdir -p /app && chown 10001:10001 /app
COPY --from=build --chown=10001:10001 /workspace/target/nmk-backend-0.0.1-SNAPSHOT.jar /app/app.jar
USER 10001:10001
# Render's default web-service port; Render may override PORT at runtime.
ENV PORT=10000
EXPOSE 10000
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-Djava.security.egd=file:/dev/./urandom", "-jar", "/app/app.jar"]
