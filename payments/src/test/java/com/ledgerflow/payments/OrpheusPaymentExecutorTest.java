package com.ledgerflow.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

/**
 * Orpheus executor (ADR 0015): Pre-RPC reserves + runs app work in one transaction, the RPC phase
 * touches no store, Post-RPC persists + completes in one transaction, and transient failures go
 * through a status query before any retry.
 */
class OrpheusPaymentExecutorTest {
  /** In-memory stand-in for the sharded Postgres master: same reserve/complete/abandon contract. */
  static class FakeStore implements IdempotencyStore {
    record Entry(String fingerprint, String state, String body, int status) {}

    final Map<String, Entry> records = new HashMap<>();
    final List<String> calls = new ArrayList<>();

    @Override
    public Reservation reserve(String scope, String key, String fingerprint) {
      calls.add("reserve");
      Entry existing = records.get(scope + "|" + key);
      if (existing != null) {
        if ("COMPLETED".equals(existing.state())) {
          if (!existing.fingerprint().equals(fingerprint)) {
            throw new IdempotencyConflictException("same key, different request");
          }
          return Reservation.replay(existing.body(), existing.status());
        }
        throw new IdempotencyInProgressException("twin request in progress");
      }
      records.put(scope + "|" + key, new Entry(fingerprint, "IN_PROGRESS", null, 0));
      return Reservation.fresh();
    }

    @Override
    public void complete(
        String scope, String key, String fingerprint, String responseJson, int httpStatus) {
      calls.add("complete");
      Entry existing = records.get(scope + "|" + key);
      records.put(
          scope + "|" + key,
          new Entry(existing.fingerprint(), "COMPLETED", responseJson, httpStatus));
    }

    @Override
    public void abandon(String scope, String key) {
      calls.add("abandon");
      records.remove(scope + "|" + key);
    }
  }

  /** Fake PSP: scripted charge outcomes + a status-query map, counting charge calls. */
  static class FakeProvider implements PaymentProvider {
    final List<PaymentProviderResult> scriptedCharges = new ArrayList<>();
    final Map<String, PaymentProviderResult> statusByKey = new HashMap<>();
    int chargeCalls;

    @Override
    public PaymentProviderResult charge(PaymentChargeRequest request) {
      chargeCalls++;
      if (!scriptedCharges.isEmpty()) {
        PaymentProviderResult next = scriptedCharges.remove(0);
        if (next == null) {
          throw new ProviderUnavailableException("scripted PSP outage");
        }
        return next;
      }
      return PaymentProviderResult.succeeded("ch_test_" + chargeCalls);
    }

    @Override
    public Optional<PaymentProviderResult> statusQuery(String idempotencyKey) {
      return Optional.ofNullable(statusByKey.get(idempotencyKey));
    }
  }

  private OrpheusPaymentExecutor executor(FakeStore store) {
    PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
    return new OrpheusPaymentExecutor(txManager, store);
  }

  private PaymentChargeRequest request(String key) {
    return new PaymentChargeRequest(key, 4999, "USD", "inv_1", "Invoice inv_1", null);
  }

  @Test
  void happyPathRunsReserveThenChargeThenComplete() {
    FakeStore store = new FakeStore();
    FakeProvider provider = new FakeProvider();
    OrpheusPaymentExecutor.ExecutionResult result =
        executor(store)
            .execute(
                "scope",
                "key-1",
                "fp-1",
                provider,
                () -> "ctx",
                ctx -> request("key-1"),
                (ctx, outcome) -> new OrpheusPaymentExecutor.PostRpcOutcome("{\"ok\":true}", 200));
    assertThat(result.replayed()).isFalse();
    assertThat(result.responseJson()).isEqualTo("{\"ok\":true}");
    assertThat(store.calls).containsExactly("reserve", "complete");
    assertThat(provider.chargeCalls).isEqualTo(1);
  }

  @Test
  void replayReturnsStoredResponseWithoutRunningAnyPhase() {
    FakeStore store = new FakeStore();
    store.records.put(
        "scope|key-1", new FakeStore.Entry("fp-1", "COMPLETED", "{\"ok\":true}", 200));
    FakeProvider provider = new FakeProvider();
    OrpheusPaymentExecutor.ExecutionResult result =
        executor(store)
            .execute(
                "scope",
                "key-1",
                "fp-1",
                provider,
                () -> {
                  throw new AssertionError("preRpc must not run on replay");
                },
                ctx -> request("key-1"),
                (ctx, outcome) -> {
                  throw new AssertionError("postRpc must not run on replay");
                });
    assertThat(result.replayed()).isTrue();
    assertThat(result.responseJson()).isEqualTo("{\"ok\":true}");
    assertThat(result.httpStatus()).isEqualTo(200);
    assertThat(provider.chargeCalls).isZero();
  }

  @Test
  void sameKeyDifferentFingerprintIsAConflict() {
    FakeStore store = new FakeStore();
    store.records.put(
        "scope|key-1", new FakeStore.Entry("fp-other", "COMPLETED", "{\"ok\":true}", 200));
    assertThatThrownBy(
            () ->
                executor(store)
                    .execute(
                        "scope",
                        "key-1",
                        "fp-1",
                        new FakeProvider(),
                        () -> "ctx",
                        ctx -> request("key-1"),
                        (ctx, outcome) -> new OrpheusPaymentExecutor.PostRpcOutcome("{}", 200)))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void transientFailureFindsTheChargeByStatusQueryInsteadOfRecharging() {
    FakeStore store = new FakeStore();
    FakeProvider provider = new FakeProvider();
    provider.scriptedCharges.add(null); // first charge throws (PSP outage)
    provider.statusByKey.put("key-1", PaymentProviderResult.succeeded("ch_found"));
    OrpheusPaymentExecutor.ExecutionResult result =
        executor(store)
            .execute(
                "scope",
                "key-1",
                "fp-1",
                provider,
                () -> "ctx",
                ctx -> request("key-1"),
                (ctx, outcome) -> {
                  assertThat(outcome.providerReference()).isEqualTo("ch_found");
                  return new OrpheusPaymentExecutor.PostRpcOutcome("{\"ok\":true}", 200);
                });
    assertThat(result.replayed()).isFalse();
    assertThat(provider.chargeCalls).isEqualTo(1); // never re-charged
  }

  @Test
  void transientFailureWithNoRecordRetriesOnceThenAbandons() {
    FakeStore store = new FakeStore();
    FakeProvider provider = new FakeProvider();
    provider.scriptedCharges.add(null);
    provider.scriptedCharges.add(null);
    assertThatThrownBy(
            () ->
                executor(store)
                    .execute(
                        "scope",
                        "key-1",
                        "fp-1",
                        provider,
                        () -> "ctx",
                        ctx -> request("key-1"),
                        (ctx, outcome) -> new OrpheusPaymentExecutor.PostRpcOutcome("{}", 200)))
        .isInstanceOf(ProviderUnavailableException.class);
    assertThat(provider.chargeCalls).isEqualTo(2); // bounded: first + one retry
    assertThat(store.calls).containsExactly("reserve", "abandon");
  }

  @Test
  void twinInProgressRequestIsRejected() {
    FakeStore store = new FakeStore();
    store.records.put("scope|key-1", new FakeStore.Entry("fp-1", "IN_PROGRESS", null, 0));
    assertThatThrownBy(
            () ->
                executor(store)
                    .execute(
                        "scope",
                        "key-1",
                        "fp-1",
                        new FakeProvider(),
                        () -> "ctx",
                        ctx -> request("key-1"),
                        (ctx, outcome) -> new OrpheusPaymentExecutor.PostRpcOutcome("{}", 200)))
        .isInstanceOf(IdempotencyInProgressException.class);
  }
}
