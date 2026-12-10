package com.ledgerflow.invoicing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Invoice payment edges: partial, over-, wrong-currency, zero-amount, void-after-payment. */
@ExtendWith(MockitoExtension.class)
class InvoicePaymentTest {
  @Mock InvoiceRepository repository;

  private InvoiceService service() {
    return new InvoiceService(repository);
  }

  private Invoice openInvoice(long cents) {
    Invoice inv = new Invoice("sub_demo_001", cents, "USD", LocalDate.of(2026, 12, 15));
    inv.transitionTo(InvoiceStatus.OPEN);
    return inv;
  }

  @Test
  void partialPaymentsAccumulateAndCompleteOnFullAmount() {
    Invoice inv = openInvoice(10000);
    inv.recordPayment(4000, "USD");
    assertThat(inv.getStatus()).isEqualTo(InvoiceStatus.OPEN);
    assertThat(inv.getAmountPaidCents()).isEqualTo(4000);
    assertThat(inv.getAmountDueCents()).isEqualTo(6000);
    inv.recordPayment(6000, "USD");
    assertThat(inv.getStatus()).isEqualTo(InvoiceStatus.PAID);
    assertThat(inv.getAmountDueCents()).isZero();
  }

  @Test
  void sameInvoicePaidTwiceIsRejected() {
    Invoice inv = openInvoice(5000);
    inv.recordPayment(5000, "USD");
    assertThat(inv.getStatus()).isEqualTo(InvoiceStatus.PAID);
    assertThatThrownBy(() -> inv.recordPayment(5000, "USD"))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void overpaymentIsRejectedNotAbsorbed() {
    Invoice inv = openInvoice(5000);
    assertThatThrownBy(() -> inv.recordPayment(5001, "USD"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("overpayment");
    assertThat(inv.getAmountPaidCents()).isZero();
    assertThat(inv.getStatus()).isEqualTo(InvoiceStatus.OPEN);
  }

  @Test
  void paymentInWrongCurrencyIsRejected() {
    Invoice inv = openInvoice(5000);
    assertThatThrownBy(() -> inv.recordPayment(5000, "EUR"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("currency mismatch");
  }

  @Test
  void zeroOrNegativePaymentIsRejected() {
    Invoice inv = openInvoice(5000);
    assertThatThrownBy(() -> inv.recordPayment(0, "USD"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> inv.recordPayment(-100, "USD"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void paymentOnDraftInvoiceIsRejected() {
    Invoice inv = new Invoice("sub_demo_001", 5000, "USD", LocalDate.of(2026, 12, 15));
    assertThatThrownBy(() -> inv.recordPayment(5000, "USD"))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void voidingAPartiallyPaidInvoiceIsRejected() {
    Invoice inv = openInvoice(10000);
    inv.recordPayment(4000, "USD");
    assertThatThrownBy(() -> inv.transitionTo(InvoiceStatus.VOID))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("refund first");
  }

  @Test
  void zeroAmountInvoiceCanBeIssuedAndMarkedPaid() {
    when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    Invoice zero = service().generate("sub_demo_001", 0, "USD");
    when(repository.findById(zero.getId())).thenReturn(Optional.of(zero));
    assertThat(zero.getAmountCents()).isZero();
    service().issue(zero.getId());
    assertThat(zero.getStatus()).isEqualTo(InvoiceStatus.OPEN);
    service().markPaid(zero.getId());
    assertThat(zero.getStatus()).isEqualTo(InvoiceStatus.PAID);
  }

  @Test
  void generateRejectsNegativeAmount() {
    assertThatThrownBy(() -> service().generate("sub_demo_001", -1, "USD"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void applyPaymentViaServiceAccumulates() {
    Invoice inv = openInvoice(8000);
    when(repository.findById(inv.getId())).thenReturn(Optional.of(inv));
    when(repository.save(any())).thenAnswer(i -> i.getArgument(0));
    Invoice after = service().applyPayment(inv.getId(), 3000, "USD");
    assertThat(after.getAmountPaidCents()).isEqualTo(3000);
    assertThat(after.getStatus()).isEqualTo(InvoiceStatus.OPEN);
  }
}
