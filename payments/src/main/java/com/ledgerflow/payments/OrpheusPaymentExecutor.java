package com.ledgerflow.payments;

import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Orpheus-style payment executor: every external payment call runs as three phases, modelled on
 * Airbnb's Orpheus idempotency library as described in "Avoiding double payments in a distributed
 * payments system" (see docs/real-world-model.md). All code here is original; the pattern is the
 * borrowed part.
 *
 * <ol>
 *   <li><b>Pre-RPC</b> — one transaction, opened by this executor: reserve the idempotency key in
 *       the store, then run the caller's {@code preRpc} work (validation, creating the
 *       PaymentIntent) in the <i>same</i> transaction, so library and application writes commit
 *       together or not at all. A completed key replays its stored response and the caller's work
 *       never runs.
 *   <li><b>RPC</b> — the external call, with <b>no database access</b>: no store call, no
 *       repository call, no transaction. On a transient failure the executor first does an
 *       idempotent status query — if the first charge actually went through and only its response
 *       was lost, the query finds it and no second charge is attempted — and only then retries the
 *       charge once, with the same key. Bounded: at most two charge attempts.
 *   <li><b>Post-RPC</b> — one transaction: the caller's {@code postRpc} work (persist the outcome,
 *       apply the invoice payment, post the ledger entry) and marking the reservation COMPLETED
 *       with the stored response, in the same commit.
 * </ol>
 *
 * <p>Ground rules, enforced by construction (the executor never calls the store inside the RPC
 * phase, and the phases are separate methods): no network calls in Pre/Post-RPC, no DB access in
 * RPC. A charge whose outcome stays unknown after the bounded retries abandons its reservation and
 * propagates {@link ProviderUnavailableException} — the next retry re-executes from Pre-RPC, and
 * the provider-side idempotency key is what prevents a double charge if the first attempt did in
 * fact land.
 */
@Service
public class OrpheusPaymentExecutor {
  private static final Logger log = LoggerFactory.getLogger(OrpheusPaymentExecutor.class);

  /** At most two charge attempts per execution: the first, plus one retry after a status query. */
  private static final int MAX_CHARGE_ATTEMPTS = 2;

  private final TransactionTemplate transactions;
  private final IdempotencyStore store;

  public OrpheusPaymentExecutor(
      PlatformTransactionManager transactionManager, IdempotencyStore store) {
    this.transactions = new TransactionTemplate(transactionManager);
    this.store = store;
  }

  /**
   * Run one idempotent payment through Pre-RPC / RPC / Post-RPC.
   *
   * @param scope idempotency scope (e.g. {@code payments:charge-invoice})
   * @param key client-supplied (or generated) idempotency key, ≤ 200 chars
   * @param fingerprint SHA-256 of the canonical request, for same-key/different-request detection
   * @param provider the PSP adapter — called only in the RPC phase
   * @param preRpc application work for Pre-RPC (validate, create the PaymentIntent); runs in the
   *     Pre-RPC transaction
   * @param chargeRequest builds the PSP charge request from the Pre-RPC context
   * @param postRpc application work for Post-RPC (persist the outcome); runs in the Post-RPC
   *     transaction and returns the response to store for replays
   * @return the outcome: replayed or freshly executed, with the response body and HTTP status
   */
  public <C> ExecutionResult execute(
      String scope,
      String key,
      String fingerprint,
      PaymentProvider provider,
      Supplier<C> preRpc,
      Function<C, PaymentChargeRequest> chargeRequest,
      BiFunction<C, PaymentProviderResult, PostRpcOutcome> postRpc) {
    // Phase 1 — Pre-RPC: one transaction for the reservation + the caller's work.
    PreRpcResult<C> pre =
        transactions.execute(
            status -> {
              IdempotencyStore.Reservation reservation = store.reserve(scope, key, fingerprint);
              if (reservation.kind() == IdempotencyStore.Reservation.Kind.REPLAY) {
                return new PreRpcResult<C>(null, reservation);
              }
              return new PreRpcResult<>(preRpc.get(), null);
            });
    if (pre == null) {
      throw new IllegalStateException("Pre-RPC transaction returned no result");
    }
    if (pre.reservation() != null) {
      log.info("Idempotency replay: scope={} key={}", scope, key);
      return new ExecutionResult(
          true, pre.reservation().responseJson(), pre.reservation().httpStatus());
    }

    // Phase 2 — RPC: the external call only. No store, no repository, no transaction.
    C context = pre.context();
    PaymentProviderResult outcome;
    try {
      outcome = chargeWithStatusQueryRetry(provider, chargeRequest.apply(context), key);
    } catch (ProviderUnavailableException e) {
      // Outcome unknown after bounded retries: abandon the reservation so the
      // next retry re-executes, and propagate (the controller maps it to 503).
      abandonBestEffort(scope, key);
      throw e;
    }

    // Phase 3 — Post-RPC: one transaction for the outcome + completing the reservation.
    PostRpcOutcome stored =
        transactions.execute(
            status -> {
              PostRpcOutcome result = postRpc.apply(context, outcome);
              store.complete(scope, key, fingerprint, result.responseJson(), result.httpStatus());
              return result;
            });
    return new ExecutionResult(false, stored.responseJson(), stored.httpStatus());
  }

  /**
   * Charge, with the Orpheus retry rule: on a transient failure, first ask the provider what
   * happened to this key; only if the provider has no record of it, charge once more with the same
   * key. A charge that landed but whose response was lost is found by the query, never re-charged.
   */
  private PaymentProviderResult chargeWithStatusQueryRetry(
      PaymentProvider provider, PaymentChargeRequest request, String key) {
    for (int attempt = 1; attempt <= MAX_CHARGE_ATTEMPTS; attempt++) {
      try {
        return provider.charge(request);
      } catch (ProviderUnavailableException e) {
        log.warn(
            "PSP charge attempt {}/{} failed transiently (key={}): {}",
            attempt,
            MAX_CHARGE_ATTEMPTS,
            key,
            e.getMessage());
        Optional<PaymentProviderResult> known = statusQueryBestEffort(provider, key);
        if (known.isPresent()) {
          log.info("Status query found the charge for key={} — not re-charging", key);
          return known.get();
        }
        if (attempt == MAX_CHARGE_ATTEMPTS) {
          throw e;
        }
        // Otherwise loop: one retry with the same key.
      }
    }
    throw new IllegalStateException("unreachable: retry loop always returns or throws");
  }

  private Optional<PaymentProviderResult> statusQueryBestEffort(
      PaymentProvider provider, String key) {
    try {
      return provider.statusQuery(key);
    } catch (RuntimeException e) {
      log.warn("PSP status query failed for key={}: {}", key, e.getMessage());
      return Optional.empty();
    }
  }

  private void abandonBestEffort(String scope, String key) {
    try {
      transactions.execute(
          status -> {
            store.abandon(scope, key);
            return null;
          });
    } catch (RuntimeException e) {
      // The charge already failed; a stale IN_PROGRESS reservation is reclaimed
      // by the store after its timeout, so this must not mask the real error.
      log.warn("Failed to abandon idempotency reservation (scope={}, key={})", scope, key, e);
    }
  }

  private record PreRpcResult<C>(C context, IdempotencyStore.Reservation reservation) {}

  /** What Post-RPC returns: the response body stored for replays, and its HTTP status. */
  public record PostRpcOutcome(String responseJson, int httpStatus) {}

  /** The execution outcome: whether the response was replayed, and the response itself. */
  public record ExecutionResult(boolean replayed, String responseJson, int httpStatus) {}
}
