# LedgerFlow app — multi-stage build (Java 21). The build context is the
# repository root: the app depends on the billing-core, ledger,
# invoicing, reconciliation and metering library modules, so they are
# all copied in and built with `-pl ledgerflow-app -am`. Previously
# this Dockerfile expected a prebuilt jar at ./target, which meant
# `docker compose up --build` could not build the app on a fresh
# checkout; the multi-stage build fixes that.
# No secrets are baked into the image.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY billing-core/pom.xml billing-core/pom.xml
COPY ledger/pom.xml ledger/pom.xml
COPY invoicing/pom.xml invoicing/pom.xml
COPY reconciliation/pom.xml reconciliation/pom.xml
COPY metering/pom.xml metering/pom.xml
COPY metering-service/pom.xml metering-service/pom.xml
COPY ledgerflow-app/pom.xml ledgerflow-app/pom.xml
COPY billing-core/src billing-core/src
COPY ledger/src ledger/src
COPY invoicing/src invoicing/src
COPY reconciliation/src reconciliation/src
COPY metering/src metering/src
COPY metering-service/src metering-service/src
COPY ledgerflow-app/src ledgerflow-app/src
RUN mvn -q -pl ledgerflow-app -am -DskipTests package

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S ledgerflow && adduser -S ledgerflow -G ledgerflow
COPY --from=build /app/ledgerflow-app/target/ledgerflow-app-*.jar app.jar
USER ledgerflow
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=5s --retries=10 \
  CMD wget -qO- http://localhost:8080/actuator/health || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "app.jar"]
