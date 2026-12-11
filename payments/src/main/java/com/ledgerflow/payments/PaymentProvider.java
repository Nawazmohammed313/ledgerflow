package com.ledgerflow.payments;

/**
 * The PSP adapter boundary. One method per PSP operation, all keyed by the idempotency key so a
 * retried call lands exactly once at the provider. Implementations must never touch the database:
 * the Orpheus executor calls them only in the RPC phase, where DB access is forbidden (see {@link
 * OrpheusPaymentExecutor}).
 *
 * <p>The only production-grade implementation a portfolio project should ship is the PSP's own SDK
 * (Stripe, Adyen, …). This codebase ships {@link SimulatedPaymentProvider} — a deterministic,
 * in-memory demo that performs no network I/O — and no real PSP integration (see ADR 0015).
 */
public interface PaymentProvider {
  /**
   * Charge the amount. Throws {@link ProviderUnavailableException} when the PSP cannot be reached
   * or answers 5xx / rate-limit — a transient failure the executor retries after an idempotent
   * status query. A business decline is a returned {@link PaymentProviderResult#failed}, never an
   * exception.
   */
  PaymentProviderResult charge(PaymentChargeRequest request) throws ProviderUnavailableException;

  /**
   * Idempotent status query: what happened to the charge for this key? Used by the executor on
   * retry <i>before</i> re-charging — if the first charge actually went through and only its
   * response was lost, the query finds it and no second charge is attempted. Returns empty when the
   * provider has no record of the key.
   */
  java.util.Optional<PaymentProviderResult> statusQuery(String idempotencyKey);
}
