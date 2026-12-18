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
ENV TZ=Asia/Kolkata
EXPOSE 10000
# Keep the JVM comfortably within Render's 512 MiB instance limit.
# The previous 75% heap setting left too little room for metaspace and native memory.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=45.0", "-XX:InitialRAMPercentage=15.0", "-XX:+UseSerialGC", "-Xss512k", "-Djava.security.egd=file:/dev/./urandom", "-Duser.timezone=Asia/Kolkata", "-jar", "/app/app.jar"]
