package com.ledgerflow.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

/** LedgerFlow application entry point. Scans all modules' entities/repositories. */
@SpringBootApplication(scanBasePackages = "com.ledgerflow")
@EntityScan(basePackages = "com.ledgerflow")
@EnableJpaRepositories(basePackages = "com.ledgerflow")
@EnableScheduling
public class LedgerflowApplication {
  public static void main(String[] args) {
    SpringApplication.run(LedgerflowApplication.class, args);
  }
}
