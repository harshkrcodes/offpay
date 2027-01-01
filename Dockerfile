# syntax=docker/dockerfile:1
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /build
# Dependency layer: rebuilt only when pom.xml changes
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q clean package -DskipTests && cp target/*.jar /build/app.jar

FROM eclipse-temurin:25-jre-alpine
RUN addgroup -S offpay && adduser -S -G offpay offpay
WORKDIR /app
COPY --from=build /build/app.jar app.jar
RUN chown offpay:offpay /app
USER offpay
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=5 \
  CMD wget -qO- http://127.0.0.1:8080/actuator/health | grep -q '"status":"UP"' || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
