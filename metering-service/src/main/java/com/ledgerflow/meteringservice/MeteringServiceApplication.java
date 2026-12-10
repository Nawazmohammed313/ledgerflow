package com.ledgerflow.meteringservice;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/**
 * metering-service — usage ingestion as its own deployable (ADR 0011).
 *
 * <p>This module is a thin shell: the domain (usage events, dedup, totals) lives in the {@code
 * metering} library module, which this service and the monolith app both depend on. What this
 * service adds is deployment: its own process (port 8081), its own database ({@code
 * ledgerflow_metering}), its own Kafka consumer for {@code metering.usage}, and its own
 * health/metrics endpoints. Nothing here re-implements metering logic.
 *
 * <p>Security auto-configuration is excluded on purpose: the parent pom puts
 * spring-boot-starter-security on every module's classpath (the {@code @PreAuthorize} annotations
 * need it at compile time), and without this exclusion Spring Boot would install its default chain
 * — a generated password locking every endpoint, including health. Enforcement here is {@code
 * ServiceTokenAuthFilter} (service-to-service token); user JWT auth lives in the app (ADR 0013),
 * not in this service.
 */
@SpringBootApplication(
    scanBasePackages = {"com.ledgerflow.metering", "com.ledgerflow.meteringservice"},
    exclude = {SecurityAutoConfiguration.class})
@EntityScan("com.ledgerflow.metering")
@EnableJpaRepositories("com.ledgerflow.metering")
public class MeteringServiceApplication {

  public static void main(String[] args) {
    SpringApplication.run(MeteringServiceApplication.class, args);
  }
}
