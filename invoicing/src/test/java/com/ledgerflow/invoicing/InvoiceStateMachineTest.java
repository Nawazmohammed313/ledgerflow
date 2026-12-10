package com.ledgerflow.invoicing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class InvoiceStateMachineTest {
  private Invoice invoice() {
    return new Invoice("sub_demo_001", 4999, "USD", LocalDate.of(2026, 12, 15));
  }

  @Test
  void draftCanBeIssuedThenPaid() {
    Invoice inv = invoice();
    inv.transitionTo(InvoiceStatus.OPEN);
    inv.transitionTo(InvoiceStatus.PAID);
    assertThat(inv.getStatus()).isEqualTo(InvoiceStatus.PAID);
  }

  @Test
  void paidIsTerminal() {
    Invoice inv = invoice();
    inv.transitionTo(InvoiceStatus.OPEN);
    inv.transitionTo(InvoiceStatus.PAID);
    assertThatThrownBy(() -> inv.transitionTo(InvoiceStatus.VOID))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void draftCannotBePaidDirectly() {
    assertThatThrownBy(() -> invoice().transitionTo(InvoiceStatus.PAID))
        .isInstanceOf(IllegalStateException.class);
  }
}
