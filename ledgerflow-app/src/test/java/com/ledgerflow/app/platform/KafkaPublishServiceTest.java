package com.ledgerflow.app.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ledgerflow.app.resilience.ServiceCircuitBreaker;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

/**
 * Kafka publish behind the hand-rolled breaker (ADR-0014): success, retry-then-success, failure
 * stays unpublished, open breaker fails fast without touching Kafka. Written in a VM without
 * Java/Maven — run {@code mvn test} before claiming a green build.
 */
@ExtendWith(MockitoExtension.class)
class KafkaPublishServiceTest {

  @Mock KafkaTemplate<String, String> kafka;

  private static CompletableFuture<SendResult<String, String>> ok() {
    return CompletableFuture.completedFuture(null);
  }

  private static CompletableFuture<SendResult<String, String>> failed() {
    return CompletableFuture.failedFuture(new RuntimeException("broker down"));
  }

  private KafkaPublishService service(int maxRetries, int failureThreshold) {
    return new KafkaPublishService(
        kafka, maxRetries, new ServiceCircuitBreaker(failureThreshold, Duration.ofSeconds(60)), 0L);
  }

  @Test
  void successfulPublishReturnsTrue() {
    when(kafka.send(anyString(), anyString(), anyString())).thenReturn(ok());

    assertTrue(service(2, 5).publish("billing.events", "sub_1", "{}"));

    verify(kafka, times(1)).send("billing.events", "sub_1", "{}");
  }

  @Test
  void transientFailureIsRetriedThenSucceeds() {
    when(kafka.send(anyString(), anyString(), anyString())).thenReturn(failed()).thenReturn(ok());

    assertTrue(service(2, 5).publish("billing.events", "sub_1", "{}"));

    verify(kafka, times(2)).send(anyString(), anyString(), anyString());
  }

  @Test
  void exhaustedRetriesReturnsFalseAndTheRowStaysUnpublished() {
    when(kafka.send(anyString(), anyString(), anyString())).thenReturn(failed());

    assertFalse(service(2, 5).publish("billing.events", "sub_1", "{}"));

    verify(kafka, times(3)).send(anyString(), anyString(), anyString());
  }

  @Test
  void openBreakerFailsFastWithoutCallingKafka() {
    KafkaPublishService svc = service(0, 1);
    when(kafka.send(anyString(), anyString(), anyString())).thenReturn(failed());

    // First publish fails and trips the breaker (threshold 1).
    assertFalse(svc.publish("billing.events", "sub_1", "{}"));
    assertEquals(ServiceCircuitBreaker.State.OPEN, svc.getCircuitState());

    // Second publish must not reach Kafka at all.
    assertFalse(svc.publish("billing.events", "sub_1", "{}"));
    verify(kafka, times(1)).send(anyString(), anyString(), anyString());
  }
}
