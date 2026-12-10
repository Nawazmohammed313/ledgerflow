package com.ledgerflow.invoicing;

import java.time.LocalDate;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Invoice lifecycle: generate (DRAFT), issue (OPEN), mark paid, void. */
@Service
public class InvoiceService {
  private final InvoiceRepository repository;

  public InvoiceService(InvoiceRepository repository) {
    this.repository = repository;
  }

  @Transactional
  public Invoice generate(String subscriptionId, long amountCents, String currency) {
    if (amountCents < 0) {
      throw new IllegalArgumentException("invoice amount must be >= 0");
    }
    // Zero is allowed: a $0 invoice (e.g. a fully-credited period) is
    // a real invoice. It is issued like any other and settled with
    // markPaid() — recordPayment() rejects a $0 payment, so the two
    // paths cannot be confused.
    Invoice invoice =
        new Invoice(subscriptionId, amountCents, currency, LocalDate.now().plusDays(14));
    return repository.save(invoice);
  }

  /** Apply a (possibly partial) payment; see {@link Invoice#recordPayment}. */
  @Transactional
  public Invoice applyPayment(String invoiceId, long paymentCents, String currency) {
    Invoice invoice = get(invoiceId);
    invoice.recordPayment(paymentCents, currency);
    return repository.save(invoice);
  }

  @Transactional
  public Invoice issue(String invoiceId) {
    Invoice invoice = get(invoiceId);
    invoice.transitionTo(InvoiceStatus.OPEN);
    return repository.save(invoice);
  }

  @Transactional
  public Invoice markPaid(String invoiceId) {
    Invoice invoice = get(invoiceId);
    invoice.transitionTo(InvoiceStatus.PAID);
    return repository.save(invoice);
  }

  @Transactional
  public Invoice voidInvoice(String invoiceId) {
    Invoice invoice = get(invoiceId);
    invoice.transitionTo(InvoiceStatus.VOID);
    return repository.save(invoice);
  }

  public Invoice get(String invoiceId) {
    return repository
        .findById(invoiceId)
        .orElseThrow(() -> new IllegalArgumentException("unknown invoice: " + invoiceId));
  }

  public List<Invoice> listAll() {
    return repository.findAll();
  }

  /** Bounded list (max 100) for the list endpoint — never the whole table. */
  public List<Invoice> listAll(int limit) {
    int capped = Math.max(1, Math.min(limit, 100));
    return repository.findAll(PageRequest.of(0, capped)).getContent();
  }

  /**
   * Offset page for the admin list endpoint (capped size; see ADR-0010 for why the hot lists use
   * cursors and this one uses a bounded offset page).
   */
  public Page<Invoice> listPage(int page, int size) {
    int cappedSize = Math.max(1, Math.min(size, 100));
    return repository.findAll(PageRequest.of(Math.max(0, page), cappedSize));
  }
}
