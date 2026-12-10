# metering-service — multi-stage build (Java 21). The build context is
# the repository root: the service depends on the metering library
# module and the parent pom, so all three are copied in.
# No secrets are baked into the image.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY metering/pom.xml metering/pom.xml
COPY metering-service/pom.xml metering-service/pom.xml
COPY metering/src metering/src
COPY metering-service/src metering-service/src
RUN mvn -q -pl metering-service -am -DskipTests package

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S ledgerflow && adduser -S ledgerflow -G ledgerflow
COPY --from=build /app/metering-service/target/metering-service-*.jar app.jar
USER ledgerflow
EXPOSE 8081
HEALTHCHECK --interval=10s --timeout=5s --retries=10 \
  CMD wget -qO- http://localhost:8081/actuator/health || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "app.jar"]
