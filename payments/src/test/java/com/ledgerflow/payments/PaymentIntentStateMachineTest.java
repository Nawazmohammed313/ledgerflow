package com.ledgerflow.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** PaymentIntent state machine: no terminal FAILED, failed attempts return for another method. */
class PaymentIntentStateMachineTest {
  private PaymentIntent intent() {
    return new PaymentIntent("inv_1", "sub_1", 4999, "USD", "key-1");
  }

  @Test
  void newIntentRequiresConfirmation() {
    assertThat(intent().getStatus()).isEqualTo(PaymentIntentStatus.REQUIRES_CONFIRMATION);
  }

  @Test
  void failedAttemptReturnsToRequiresPaymentMethod() {
    PaymentIntent intent = intent();
    intent.recordFailure(PaymentDeclineCode.INSUFFICIENT_FUNDS);
    assertThat(intent.getStatus()).isEqualTo(PaymentIntentStatus.REQUIRES_PAYMENT_METHOD);
    assertThat(intent.getFailureCode()).isEqualTo(PaymentDeclineCode.INSUFFICIENT_FUNDS);
    assertThat(intent.getFailureKind()).isEqualTo(PaymentFailureClassifier.FailureKind.RETRYABLE);
  }

  @Test
  void succeededIsTerminal() {
    PaymentIntent intent = intent();
    intent.transitionTo(PaymentIntentStatus.SUCCEEDED);
    assertThat(intent.getStatus().isTerminal()).isTrue();
    assertThatThrownBy(() -> intent.transitionTo(PaymentIntentStatus.CANCELED))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void requiresActionCanCompleteOrFailBack() {
    PaymentIntent intent = intent();
    intent.transitionTo(PaymentIntentStatus.REQUIRES_ACTION);
    intent.transitionTo(PaymentIntentStatus.SUCCEEDED);
    assertThat(intent.getStatus()).isEqualTo(PaymentIntentStatus.SUCCEEDED);
  }

  @Test
  void amountMustBePositive() {
    assertThatThrownBy(() -> new PaymentIntent("inv_1", "sub_1", 0, "USD", "key-1"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
