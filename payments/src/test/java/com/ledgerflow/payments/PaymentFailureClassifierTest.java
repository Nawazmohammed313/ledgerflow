package com.ledgerflow.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Hard declines never retry; soft/transient failures do; auth-required is not a failure. */
class PaymentFailureClassifierTest {
  @Test
  void hardDeclinesAreNonRetryable() {
    for (PaymentDeclineCode code :
        new PaymentDeclineCode[] {
          PaymentDeclineCode.LOST_CARD,
          PaymentDeclineCode.STOLEN_CARD,
          PaymentDeclineCode.INCORRECT_NUMBER,
          PaymentDeclineCode.EXPIRED_CARD,
          PaymentDeclineCode.INVALID_CVC,
          PaymentDeclineCode.FRAUD_SUSPECTED
        }) {
      assertThat(PaymentFailureClassifier.isHardDecline(code)).isTrue();
      assertThat(PaymentFailureClassifier.classify(code))
          .isEqualTo(PaymentFailureClassifier.FailureKind.NON_RETRYABLE);
    }
  }

  @Test
  void softDeclinesAreRetryable() {
    for (PaymentDeclineCode code :
        new PaymentDeclineCode[] {
          PaymentDeclineCode.CARD_DECLINED,
          PaymentDeclineCode.DO_NOT_HONOR,
          PaymentDeclineCode.INSUFFICIENT_FUNDS,
          PaymentDeclineCode.PROCESSING_ERROR,
          PaymentDeclineCode.RATE_LIMITED,
          PaymentDeclineCode.NETWORK_TIMEOUT,
          PaymentDeclineCode.UNKNOWN
        }) {
      assertThat(PaymentFailureClassifier.isHardDecline(code)).isFalse();
      assertThat(PaymentFailureClassifier.classify(code))
          .isEqualTo(PaymentFailureClassifier.FailureKind.RETRYABLE);
    }
  }

  @Test
  void authenticationRequiredIsNotAClassifiableFailure() {
    assertThatThrownBy(
            () -> PaymentFailureClassifier.classify(PaymentDeclineCode.AUTHENTICATION_REQUIRED))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
