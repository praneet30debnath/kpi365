# Build stage: compile the Quarkus app (the image's own Maven; the wrapper script may carry Windows line endings).
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml ./
RUN mvn -B -q dependency:go-offline
COPY src src
RUN mvn -B -q -DskipTests package

# Runtime stage: only the JRE and the built app, running as an unprivileged user.
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY --from=build --chown=1001:1001 /src/target/quarkus-app/ /app/
USER 1001
EXPOSE 8080
# A fixed heap ceiling: Railway bills for memory used, and the container can see far more than the API needs.
# Override on Railway by setting JDK_JAVA_OPTIONS (e.g. "-Xmx1g -XX:+ExitOnOutOfMemoryError").
ENV JDK_JAVA_OPTIONS="-Xmx512m -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "-Djava.util.logging.manager=org.jboss.logmanager.LogManager", "-jar", "/app/quarkus-run.jar"]
