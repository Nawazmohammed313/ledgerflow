package com.ledgerflow.payments;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgerflow.billing.SubscriptionService;
import com.ledgerflow.invoicing.Invoice;
import com.ledgerflow.invoicing.InvoiceService;
import com.ledgerflow.invoicing.InvoiceStatus;
import com.ledgerflow.ledger.LedgerAccount;
import com.ledgerflow.ledger.LedgerLine;
import com.ledgerflow.ledger.LedgerService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The charge path: invoice → PaymentIntent → PSP → invoice paid + balanced ledger posting, run
 * through the {@link OrpheusPaymentExecutor} so a retried charge can never double-charge (see ADR
 * 0015). Webhook fulfilment lives here too, for the asynchronous completion path (see ADR 0018).
 *
 * <p>What this service does NOT do: talk to a real PSP (the wired provider is the simulated demo —
 * ADR 0015), store card details, or reintroduce authentication (auth is untouched by this change;
 * the charge endpoint follows the same {@code @PreAuthorize} convention as the other controllers).
 */
@Service
public class PaymentService {
  private static final Logger log = LoggerFactory.getLogger(PaymentService.class);
  private static final String SCOPE = "payments:charge-invoice";
  private static final int MAX_KEY_LENGTH = 200;

  private final PaymentIntentRepository intents;
  private final InvoiceService invoices;
  private final LedgerService ledger;
  private final SubscriptionService subscriptions;
  private final OrpheusPaymentExecutor executor;
  private final PaymentProvider provider;
  private final ObjectMapper mapper;

  public PaymentService(
      PaymentIntentRepository intents,
      InvoiceService invoices,
      LedgerService ledger,
      SubscriptionService subscriptions,
      OrpheusPaymentExecutor executor,
      PaymentProvider provider,
      ObjectMapper mapper) {
    this.intents = intents;
    this.invoices = invoices;
    this.ledger = ledger;
    this.subscriptions = subscriptions;
    this.executor = executor;
    this.provider = provider;
    this.mapper = mapper;
  }

  /**
   * Charge an OPEN invoice through the Orpheus executor. A replay of the same idempotency key
   * returns the stored {@link ChargeResult} without touching the PSP or the invoice.
   *
   * @param idempotencyKey client key; when blank a fresh key is generated (retries without a key
   *     are not deduplicated — send a key).
   * @param scenario demo scenario for the simulated provider (null = succeed); ignored by a real
   *     provider.
   */
  public ChargeResult chargeInvoice(String invoiceId, String idempotencyKey, String scenario) {
    String key = idempotencyKey == null || idempotencyKey.isBlank() ? newKey() : idempotencyKey;
    if (key.length() > MAX_KEY_LENGTH) {
      throw new IllegalArgumentException("Idempotency-Key too long (max 200 chars)");
    }
    String fingerprint = fingerprint(invoiceId, scenario);
    OrpheusPaymentExecutor.ExecutionResult execution =
        executor.execute(
            SCOPE,
            key,
            fingerprint,
            provider,
            () -> preRpc(invoiceId, key),
            ctx ->
                new PaymentChargeRequest(
                    key,
                    ctx.amountDueCents(),
                    ctx.invoice().getCurrency(),
                    invoiceId,
                    "Invoice " + invoiceId,
                    scenario),
            (ctx, outcome) -> postRpc(ctx, outcome));
    try {
      ChargeResult result = mapper.readValue(execution.responseJson(), ChargeResult.class);
      return result.withReplayed(execution.replayed());
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("stored charge result is not valid JSON", e);
    }
  }

  public PaymentIntent getPaymentIntent(String paymentIntentId) {
    return intents
        .findById(paymentIntentId)
        .orElseThrow(
            () -> new IllegalArgumentException("unknown payment intent: " + paymentIntentId));
  }

  // ---- Pre-RPC (runs inside the executor's Pre-RPC transaction) ----

  private ChargeContext preRpc(String invoiceId, String key) {
    Invoice invoice = invoices.get(invoiceId);
    if (invoice.getStatus() != InvoiceStatus.OPEN) {
      throw new IllegalStateException(
          "only OPEN invoices can be charged, not " + invoice.getStatus());
    }
    long amountDue = invoice.getAmountDueCents();
    if (amountDue <= 0) {
      // A zero-amount invoice is settled with mark-paid, never with a charge
      // (Invoice.recordPayment rejects a $0 payment for the same reason).
      throw new IllegalArgumentException(
          "invoice " + invoiceId + " has nothing due; settle it with mark-paid");
    }
    // A retry after a transient failure reuses the intent created by the abandoned attempt
    // instead of opening a second one for the same key.
    Optional<PaymentIntent> existing = intents.findByIdempotencyKey(key);
    if (existing.isPresent()) {
      PaymentIntent intent = existing.get();
      if (!intent.getInvoiceId().equals(invoiceId)
          || intent.getAmountCents() != amountDue
          || !intent.getCurrency().equals(invoice.getCurrency())) {
        throw new IllegalStateException(
            "idempotency key " + key + " was already used for a different charge");
      }
      return new ChargeContext(intent, invoice, amountDue);
    }
    PaymentIntent intent =
        new PaymentIntent(
            invoiceId, invoice.getSubscriptionId(), amountDue, invoice.getCurrency(), key);
    return new ChargeContext(intents.save(intent), invoice, amountDue);
  }

  // ---- Post-RPC (runs inside the executor's Post-RPC transaction) ----

  private OrpheusPaymentExecutor.PostRpcOutcome postRpc(
      ChargeContext ctx, PaymentProviderResult outcome) {
    PaymentIntent intent = ctx.intent();
    ChargeResult result =
        switch (outcome.outcome()) {
          case SUCCEEDED -> {
            intent.setProviderReference(outcome.providerReference());
            intent.transitionTo(PaymentIntentStatus.SUCCEEDED);
            intents.save(intent);
            Invoice paid =
                invoices.applyPayment(
                    ctx.invoice().getId(), ctx.amountDueCents(), ctx.invoice().getCurrency());
            // Balanced posting for the collection: cash in, receivable down.
            ledger.post(
                "payment:" + intent.getId(),
                List.of(
                    new LedgerLine(LedgerAccount.CASH, ctx.amountDueCents(), 0),
                    new LedgerLine(LedgerAccount.ACCOUNTS_RECEIVABLE, 0, ctx.amountDueCents())));
            if (paid.getStatus() == InvoiceStatus.PAID) {
              recordSuccessfulPaymentBestEffort(ctx.invoice().getSubscriptionId());
            }
            yield new ChargeResult(
                intent.getId(),
                PaymentIntentStatus.SUCCEEDED,
                ctx.amountDueCents(),
                ctx.invoice().getCurrency(),
                outcome.providerReference(),
                null,
                null,
                false);
          }
          case REQUIRES_ACTION -> {
            intent.setProviderReference(outcome.providerReference());
            intent.transitionTo(PaymentIntentStatus.REQUIRES_ACTION);
            intents.save(intent);
            yield new ChargeResult(
                intent.getId(),
                PaymentIntentStatus.REQUIRES_ACTION,
                ctx.amountDueCents(),
                ctx.invoice().getCurrency(),
                outcome.providerReference(),
                null,
                null,
                false);
          }
          case FAILED -> {
            intent.recordFailure(outcome.declineCode());
            intents.save(intent);
            // A failed charge is a dunning event: retryable failures schedule retries,
            // hard declines exhaust immediately (see DunningPolicy). Guarded — a
            // failed charge must still be recorded even if dunning cannot apply
            // (e.g. the subscription is paused).
            recordFailedPaymentBestEffort(
                ctx.invoice().getSubscriptionId(),
                PaymentFailureClassifier.classify(outcome.declineCode())
                    == PaymentFailureClassifier.FailureKind.RETRYABLE);
            yield new ChargeResult(
                intent.getId(),
                PaymentIntentStatus.REQUIRES_PAYMENT_METHOD,
                ctx.amountDueCents(),
                ctx.invoice().getCurrency(),
                null,
                outcome.declineCode(),
                PaymentFailureClassifier.classify(outcome.declineCode()),
                false);
          }
        };
    try {
      // A failed charge is stored with 402, so a replay answers with the same
      // status the first attempt got — Stripe replays saved responses including
      // their status code.
      int httpStatus = outcome.outcome() == PaymentProviderResult.Outcome.FAILED ? 402 : 200;
      return new OrpheusPaymentExecutor.PostRpcOutcome(
          mapper.writeValueAsString(result), httpStatus);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("cannot serialise charge result", e);
    }
  }

  // ---- Webhook fulfilment (no external call — plain transaction, no Orpheus phases) ----

  /**
   * Fulfil a {@code payment_intent.succeeded} webhook: the PSP says the money moved, so apply the
   * payment and post the ledger entry. Idempotent: an already-PAID invoice is a no-op, and the
   * caller dedupes on the webhook event id before calling here (see ADR 0018). Returns false when
   * the reference is unknown or the amount does not match the invoice — the event payload's amount
   * is never trusted over the local invoice.
   */
  @Transactional
  public boolean fulfilFromWebhook(String providerReference, long amountCents, String currency) {
    Optional<PaymentIntent> found = intents.findByProviderReference(providerReference);
    if (found.isEmpty()) {
      log.warn("Webhook for unknown provider reference {}", providerReference);
      return false;
    }
    PaymentIntent intent = found.get();
    Invoice invoice = invoices.get(intent.getInvoiceId());
    if (invoice.getStatus() == InvoiceStatus.PAID) {
      return true; // already fulfilled — at-least-once webhook delivery.
    }
    if (invoice.getStatus() != InvoiceStatus.OPEN) {
      log.warn(
          "Webhook for invoice {} in status {} — not applying payment",
          invoice.getId(),
          invoice.getStatus());
      return false;
    }
    if (amountCents != invoice.getAmountDueCents() || !currency.equals(invoice.getCurrency())) {
      log.warn(
          "Webhook amount {} {} does not match invoice {} due {} {} — not applying payment",
          amountCents,
          currency,
          invoice.getId(),
          invoice.getAmountDueCents(),
          invoice.getCurrency());
      return false;
    }
    if (!intent.getStatus().canTransitionTo(PaymentIntentStatus.SUCCEEDED)) {
      log.warn(
          "Webhook for intent {} in status {} — cannot mark succeeded",
          intent.getId(),
          intent.getStatus());
      return false;
    }
    intent.setProviderReference(providerReference);
    intent.transitionTo(PaymentIntentStatus.SUCCEEDED);
    intents.save(intent);
    Invoice paid = invoices.applyPayment(invoice.getId(), amountCents, currency);
    ledger.post(
        "payment:" + intent.getId(),
        List.of(
            new LedgerLine(LedgerAccount.CASH, amountCents, 0),
            new LedgerLine(LedgerAccount.ACCOUNTS_RECEIVABLE, 0, amountCents)));
    if (paid.getStatus() == InvoiceStatus.PAID) {
      recordSuccessfulPaymentBestEffort(invoice.getSubscriptionId());
    }
    return true;
  }

  /** Record a {@code payment_intent.payment_failed} webhook on the intent, if it is known. */
  @Transactional
  public boolean recordFailureFromWebhook(String providerReference, PaymentDeclineCode code) {
    Optional<PaymentIntent> found = intents.findByProviderReference(providerReference);
    if (found.isEmpty() || found.get().getStatus().isTerminal()) {
      return false;
    }
    PaymentIntent intent = found.get();
    if (code == PaymentDeclineCode.AUTHENTICATION_REQUIRED) {
      // Not a failure: the customer must authenticate (3-D Secure). The intent waits.
      if (intent.getStatus().canTransitionTo(PaymentIntentStatus.REQUIRES_ACTION)) {
        intent.transitionTo(PaymentIntentStatus.REQUIRES_ACTION);
        intents.save(intent);
      }
      return true;
    }
    intent.recordFailure(code);
    intents.save(intent);
    return true;
  }

  private void recordSuccessfulPaymentBestEffort(String subscriptionId) {
    try {
      subscriptions.recordSuccessfulPayment(subscriptionId);
    } catch (RuntimeException e) {
      // The charge already succeeded; a missing subscription must not fail it.
      log.warn(
          "Could not restore subscription {} after payment: {}", subscriptionId, e.getMessage());
    }
  }

  private void recordFailedPaymentBestEffort(String subscriptionId, boolean retryable) {
    try {
      subscriptions.recordFailedPayment(subscriptionId, retryable);
    } catch (RuntimeException e) {
      log.warn(
          "Could not record failed payment for subscription {}: {}",
          subscriptionId,
          e.getMessage());
    }
  }

  private static String newKey() {
    return "pi_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
  }

  /** SHA-256 of the canonical charge request, for same-key/different-request detection. */
  static String fingerprint(String invoiceId, String scenario) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      String canonical = "charge-invoice\n" + invoiceId + "\n" + (scenario == null ? "" : scenario);
      return HexFormat.of().formatHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }

  private record ChargeContext(PaymentIntent intent, Invoice invoice, long amountDueCents) {}

  /** The charge outcome returned to the caller (and stored for idempotent replays). */
  public record ChargeResult(
      String paymentIntentId,
      PaymentIntentStatus status,
      long amountCents,
      String currency,
      String providerReference,
      PaymentDeclineCode failureCode,
      PaymentFailureClassifier.FailureKind failureKind,
      boolean replayed) {
    public ChargeResult withReplayed(boolean replayed) {
      return new ChargeResult(
          paymentIntentId,
          status,
          amountCents,
          currency,
          providerReference,
          failureCode,
          failureKind,
          replayed);
    }
  }
}
