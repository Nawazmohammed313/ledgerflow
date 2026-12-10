package com.ledgerflow.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ledgerflow.app.idempotency.IdempotencyService;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

@ExtendWith(MockitoExtension.class)
class IdempotencyServiceTest {
  @Mock StringRedisTemplate redis;
  @Mock ValueOperations<String, String> ops;

  @Test
  void replayReturnsStoredResponse() {
    when(redis.opsForValue()).thenReturn(ops);
    when(ops.get("idem:POST /api/v1/subscriptions:demo-sub-001"))
        .thenReturn("{\"id\":\"sub_demo_001\"}");
    IdempotencyService service = new IdempotencyService(redis);
    Optional<String> replay = service.findReplay("POST /api/v1/subscriptions", "demo-sub-001");
    assertThat(replay).contains("{\"id\":\"sub_demo_001\"}");
  }

  @Test
  void storeWritesWith24hTtl() {
    when(redis.opsForValue()).thenReturn(ops);
    IdempotencyService service = new IdempotencyService(redis);
    service.store("POST /api/v1/subscriptions", "demo-sub-001", "{}");
    verify(ops)
        .set(
            eq("idem:POST /api/v1/subscriptions:demo-sub-001"), eq("{}"), eq(Duration.ofHours(24)));
  }

  @Test
  void unknownKeyReturnsEmpty() {
    when(redis.opsForValue()).thenReturn(ops);
    when(ops.get(any())).thenReturn(null);
    IdempotencyService service = new IdempotencyService(redis);
    assertThat(service.findReplay("POST /api/v1/subscriptions", "nope")).isEmpty();
  }
}
