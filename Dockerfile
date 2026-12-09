FROM gradle:jdk23@sha256:0f425ccb62f893bce5a79473c9fedb7cbeea54fdbb73137dbc38b4aaadce28f9 AS builder
USER root
COPY . .
RUN sh ./gradlew --no-daemon build

FROM eclipse-temurin:23-jre@sha256:4972459272d4050ab14700677ac7a7511194f1d9ed333b95e886c3c8c80dedae
ENV TZ="Europe/Oslo" JAVA_TOOL_OPTIONS="-XX:+ExitOnOutOfMemoryError"
COPY --from=builder /home/gradle/build/libs/novari-qlik-sharepoint-sync*.jar /data/app.jar
CMD ["java", "-jar", "/data/app.jar"]
