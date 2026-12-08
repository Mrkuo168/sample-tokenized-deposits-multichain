# syntax=docker/dockerfile:1.7
# Multi-arch image (linux/amd64, linux/arm64):
#   docker buildx build --platform linux/amd64,linux/arm64 -t tokenized-cash-platform java/
# The jar is architecture-neutral, so the build stage runs on the build host's
# native platform and only the runtime stage is per-architecture.

FROM --platform=$BUILDPLATFORM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q package -DskipTests \
 && mkdir /out && cp target/tokenized-cash-platform-*.jar /out/app.jar \
 && cd /out && java -Djarmode=tools -jar app.jar extract --layers --launcher --destination extracted

# Distroless Java 21, runs as uid 65532 with no shell or package manager.
FROM gcr.io/distroless/java21-debian12:nonroot
WORKDIR /app
COPY --from=build /out/extracted/dependencies/ ./
COPY --from=build /out/extracted/spring-boot-loader/ ./
COPY --from=build /out/extracted/snapshot-dependencies/ ./
COPY --from=build /out/extracted/application/ ./
USER 65532:65532
EXPOSE 8080
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
