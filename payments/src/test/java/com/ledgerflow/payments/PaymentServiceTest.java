package com.ledgerflow.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.module.paramnames.ParameterNamesModule;
import com.ledgerflow.billing.SubscriptionService;
import com.ledgerflow.invoicing.Invoice;
import com.ledgerflow.invoicing.InvoiceService;
import com.ledgerflow.invoicing.InvoiceStatus;
import com.ledgerflow.ledger.LedgerService;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

/** Charge path (ADR 0015): invoice → intent → PSP → invoice paid + ledger posting, idempotent. */
@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {
  @Mock PaymentIntentRepository intents;
  @Mock InvoiceService invoices;
  @Mock LedgerService ledger;
  @Mock SubscriptionService subscriptions;
  @Mock PlatformTransactionManager txManager;

  private final Map<String, PaymentIntent> savedIntents = new HashMap<>();
  private PaymentService service;
  private SimulatedPaymentProvider provider;

  @BeforeEach
  void setUp() {
    // Shared fixtures, lenient: not every test exercises every collaborator
    // (e.g. a DRAFT rejection never reaches the idempotency store, and a
    // webhook fulfilment never touches the executor's transaction manager).
    lenient().when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
    OrpheusPaymentExecutorTest.FakeStore store = new OrpheusPaymentExecutorTest.FakeStore();
    OrpheusPaymentExecutor executor = new OrpheusPaymentExecutor(txManager, store);
    provider = new SimulatedPaymentProvider();
    ObjectMapper mapper = new ObjectMapper().registerModule(new ParameterNamesModule());
    service =
        new PaymentService(intents, invoices, ledger, subscriptions, executor, provider, mapper);
    lenient()
        .when(intents.save(any()))
        .thenAnswer(
            inv -> {
              PaymentIntent intent = inv.getArgument(0);
              savedIntents.put(intent.getId(), intent);
              return intent;
            });
    lenient()
        .when(intents.findByIdempotencyKey(anyString()))
        .thenAnswer(
            inv ->
                savedIntents.values().stream()
                    .filter(i -> i.getIdempotencyKey().equals(inv.getArgument(0)))
                    .findFirst());
  }

  private Invoice openInvoice(long cents) {
    Invoice inv = new Invoice("sub_1", cents, "USD", LocalDate.of(2026, 12, 15));
    inv.transitionTo(InvoiceStatus.OPEN);
    return inv;
  }

  /** Only the invoice lookup: for charges that never succeed, applyPayment is never called. */
  private void stubGet(Invoice inv) {
    when(invoices.get(inv.getId())).thenReturn(inv);
  }

  private void stubInvoice(Invoice inv) {
    stubGet(inv);
    when(invoices.applyPayment(eq(inv.getId()), anyLong(), eq("USD")))
        .thenAnswer(
            i -> {
              inv.recordPayment(i.getArgument(1), "USD");
              return inv;
            });
  }

  @Test
  void successfulChargePaysInvoicePostsLedgerAndReactivates() {
    Invoice inv = openInvoice(5000);
    stubInvoice(inv);
    PaymentService.ChargeResult result = service.chargeInvoice(inv.getId(), "key-1", null);
    assertThat(result.status()).isEqualTo(PaymentIntentStatus.SUCCEEDED);
    assertThat(result.replayed()).isFalse();
    assertThat(result.providerReference()).startsWith("ch_sim_");
    assertThat(inv.getStatus()).isEqualTo(InvoiceStatus.PAID);
    verify(ledger, times(1)).post(eq("payment:" + result.paymentIntentId()), any());
    verify(subscriptions, times(1)).recordSuccessfulPayment("sub_1");
  }

  @Test
  void replayReturnsStoredResultWithoutChargingOrPostingTwice() {
    Invoice inv = openInvoice(5000);
    stubInvoice(inv);
    PaymentService.ChargeResult first = service.chargeInvoice(inv.getId(), "key-1", null);
    PaymentService.ChargeResult second = service.chargeInvoice(inv.getId(), "key-1", null);
    assertThat(second.replayed()).isTrue();
    assertThat(second.paymentIntentId()).isEqualTo(first.paymentIntentId());
    assertThat(second.status()).isEqualTo(PaymentIntentStatus.SUCCEEDED);
    verify(ledger, times(1)).post(anyString(), any());
    verify(invoices, times(1)).applyPayment(eq(inv.getId()), eq(5000L), eq("USD"));
  }

  @Test
  void hardDeclineRecordsDunningWithoutRetryAndLeavesInvoiceOpen() {
    Invoice inv = openInvoice(5000);
    stubGet(inv);
    PaymentService.ChargeResult result = service.chargeInvoice(inv.getId(), "key-1", "lost_card");
    assertThat(result.status()).isEqualTo(PaymentIntentStatus.REQUIRES_PAYMENT_METHOD);
    assertThat(result.failureCode()).isEqualTo(PaymentDeclineCode.LOST_CARD);
    assertThat(result.failureKind()).isEqualTo(PaymentFailureClassifier.FailureKind.NON_RETRYABLE);
    assertThat(inv.getStatus()).isEqualTo(InvoiceStatus.OPEN);
    verify(subscriptions, times(1)).recordFailedPayment("sub_1", false);
    verify(ledger, never()).post(anyString(), any());
  }

  @Test
  void softDeclineRecordsRetryableDunning() {
    Invoice inv = openInvoice(5000);
    stubGet(inv);
    service.chargeInvoice(inv.getId(), "key-1", "insufficient_funds");
    verify(subscriptions, times(1)).recordFailedPayment("sub_1", true);
  }

  @Test
  void requiresActionLeavesInvoiceOpenWithoutLedgerPosting() {
    Invoice inv = openInvoice(5000);
    stubGet(inv);
    PaymentService.ChargeResult result =
        service.chargeInvoice(inv.getId(), "key-1", "requires_action");
    assertThat(result.status()).isEqualTo(PaymentIntentStatus.REQUIRES_ACTION);
    assertThat(inv.getStatus()).isEqualTo(InvoiceStatus.OPEN);
    verify(ledger, never()).post(anyString(), any());
  }

  @Test
  void timeoutPropagatesAndLeavesInvoiceOpen() {
    Invoice inv = openInvoice(5000);
    stubGet(inv);
    assertThatThrownBy(() -> service.chargeInvoice(inv.getId(), "key-1", "timeout"))
        .isInstanceOf(ProviderUnavailableException.class);
    assertThat(inv.getStatus()).isEqualTo(InvoiceStatus.OPEN);
    verify(ledger, never()).post(anyString(), any());
  }

  @Test
  void chargeOnDraftInvoiceIsRejected() {
    Invoice inv = new Invoice("sub_1", 5000, "USD", LocalDate.of(2026, 12, 15));
    when(invoices.get(inv.getId())).thenReturn(inv);
    assertThatThrownBy(() -> service.chargeInvoice(inv.getId(), "key-1", null))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void webhookFulfilmentIsIdempotentAndChecksTheAmount() {
    Invoice inv = openInvoice(5000);
    stubInvoice(inv);
    PaymentIntent intent = new PaymentIntent(inv.getId(), "sub_1", 5000, "USD", "key-webhook");
    intent.setProviderReference("ch_sim_webhook");
    when(intents.findByProviderReference("ch_sim_webhook")).thenReturn(Optional.of(intent));
    assertThat(service.fulfilFromWebhook("ch_sim_webhook", 5000, "USD")).isTrue();
    assertThat(inv.getStatus()).isEqualTo(InvoiceStatus.PAID);
    // Second delivery: no-op, no second posting.
    assertThat(service.fulfilFromWebhook("ch_sim_webhook", 5000, "USD")).isTrue();
    verify(ledger, times(1)).post(anyString(), any());
    // Wrong amount: refused, and applyPayment is never called for inv2.
    Invoice inv2 = openInvoice(3000);
    stubGet(inv2);
    PaymentIntent intent2 = new PaymentIntent(inv2.getId(), "sub_1", 3000, "USD", "key-webhook-2");
    intent2.setProviderReference("ch_sim_webhook2");
    when(intents.findByProviderReference("ch_sim_webhook2")).thenReturn(Optional.of(intent2));
    assertThat(service.fulfilFromWebhook("ch_sim_webhook2", 9999, "USD")).isFalse();
    assertThat(inv2.getStatus()).isEqualTo(InvoiceStatus.OPEN);
  }
}
