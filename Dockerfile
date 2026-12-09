# Build stage
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn dependency:go-offline -B
COPY src ./src
RUN mvn clean package -DskipTests -B

# Run stage (tuned for 384 MB container limit on Auth 1-2 & App 1-5)
FROM eclipse-temurin:17-jre
WORKDIR /app

COPY --from=build /app/target/*.jar app.jar

# Safe JVM defaults for 384 MB Docker memory limit under high concurrency (1000 req)
ENV JAVA_TOOL_OPTIONS="-XX:+UseSerialGC -Xms64m -Xmx144m -XX:MaxMetaspaceSize=168m -XX:ReservedCodeCacheSize=32m -Xss256k -XX:TieredStopAtLevel=1"

EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=5s --start-period=45s --retries=3 \
  CMD curl -fsS http://localhost:8080/healthz || exit 1

ENTRYPOINT ["java", "-jar", "app.jar"]
