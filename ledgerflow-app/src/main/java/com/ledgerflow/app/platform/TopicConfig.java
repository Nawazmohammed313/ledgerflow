package com.ledgerflow.app.platform;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Kafka topic definitions (ADR-0014, event-driven).
 *
 * <p>Topics used to be auto-created by the broker with 1 partition, which capped each topic at one
 * consumer thread's throughput and made ordering depend on broker defaults. Declaring them here
 * fixes the partition count at 6: the record key is the aggregate id, so all events for one
 * subscription/ledger posting land on the same partition (ordering per aggregate, parallelism
 * across aggregates), and up to 6 consumer threads can work a topic concurrently. Replication is 1
 * for local development only — production must run 3 brokers with replication factor 3 and {@code
 * min.insync.replicas=2}; see {@code k8s/README.md} and {@code docs/reliability.md}.
 */
@Configuration
public class TopicConfig {

  @Bean
  NewTopic billingEvents() {
    return TopicBuilder.name("billing.events").partitions(6).replicas(1).build();
  }

  @Bean
  NewTopic ledgerPostings() {
    return TopicBuilder.name("ledger.postings").partitions(6).replicas(1).build();
  }

  @Bean
  NewTopic meteringUsage() {
    return TopicBuilder.name("metering.usage").partitions(6).replicas(1).build();
  }

  @Bean
  NewTopic meteringUsageDlq() {
    return TopicBuilder.name("metering.usage.dlq").partitions(1).replicas(1).build();
  }
}
