package com.ledgerflow.invoicing;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * Invoice endpoints. Issue / mark-paid need OWNER or ADMIN; void is destructive and OWNER-only;
 * reads need any authenticated role (see docs/security.md). Note: invoice rows are not yet
 * tenant-partitioned (ADR 0006) — authenticated and role-gated, but per-tenant separation is a
 * roadmap item, not a claim.
 */
@RestController
@RequestMapping("/api/v1/invoices")
@Tag(name = "Invoices")
@SecurityRequirement(name = "bearerAuth")
public class InvoiceController {
  private final InvoiceService service;

  public InvoiceController(InvoiceService service) {
    this.service = service;
  }

  @Operation(
      summary = "List invoices",
      description =
          "Invoices are not yet tenant-partitioned (ADR 0006): the list is "
              + "authenticated and role-gated, but is not scoped to the caller's tenant.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "Invoices"),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token")
  })
  @GetMapping
  @PreAuthorize("isAuthenticated()")
  public List<Invoice> list(
      @Parameter(description = "Maximum rows returned", example = "100")
          @RequestParam(defaultValue = "100")
          int limit) {
    return service.listAll(limit);
  }

  /** Offset-paginated admin list (page/size, size capped at 100). */
  @Operation(
      summary = "List invoices, offset-paginated",
      description = "Admin list: page is 0-based, size is capped at 100.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "Page of invoices"),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token")
  })
  @GetMapping("/page")
  @PreAuthorize("isAuthenticated()")
  public org.springframework.data.domain.Page<Invoice> page(
      @Parameter(description = "0-based page number", example = "0")
          @RequestParam(defaultValue = "0")
          int page,
      @Parameter(description = "Page size (capped at 100)", example = "50")
          @RequestParam(defaultValue = "50")
          int size) {
    return service.listPage(page, size);
  }

  @Operation(summary = "Get one invoice")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "The invoice",
        content = @Content(schema = @Schema(implementation = Invoice.class))),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token"),
    @ApiResponse(responseCode = "404", description = "No invoice with this id")
  })
  @GetMapping("/{id}")
  @PreAuthorize("isAuthenticated()")
  public Invoice get(@PathVariable String id) {
    return service.get(id);
  }

  @Operation(
      summary = "Issue an invoice",
      description =
          "DRAFT -> OPEN. Only a DRAFT invoice can be issued; any other " + "state is a 409.")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "Invoice now OPEN",
        content = @Content(schema = @Schema(implementation = Invoice.class))),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token"),
    @ApiResponse(responseCode = "403", description = "Caller lacks OWNER or ADMIN"),
    @ApiResponse(responseCode = "404", description = "No invoice with this id"),
    @ApiResponse(responseCode = "409", description = "Illegal state transition")
  })
  @PostMapping("/{id}/issue")
  @PreAuthorize("hasAnyRole('OWNER', 'ADMIN')")
  public Invoice issue(@PathVariable String id) {
    return service.issue(id);
  }

  @Operation(
      summary = "Mark an invoice paid",
      description =
          "OPEN -> PAID. A zero-amount invoice is settled this way "
              + "(recordPayment rejects a $0 payment); any other state is a 409.")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "Invoice now PAID",
        content = @Content(schema = @Schema(implementation = Invoice.class))),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token"),
    @ApiResponse(responseCode = "403", description = "Caller lacks OWNER or ADMIN"),
    @ApiResponse(responseCode = "404", description = "No invoice with this id"),
    @ApiResponse(responseCode = "409", description = "Illegal state transition")
  })
  @PostMapping("/{id}/mark-paid")
  @PreAuthorize("hasAnyRole('OWNER', 'ADMIN')")
  public Invoice markPaid(@PathVariable String id) {
    return service.markPaid(id);
  }

  @Operation(
      summary = "Void an invoice",
      description =
          "OWNER-only and destructive. An invoice with payments recorded "
              + "cannot be voided (refund it first) — that is a 409.")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "Invoice now VOID",
        content = @Content(schema = @Schema(implementation = Invoice.class))),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token"),
    @ApiResponse(responseCode = "403", description = "Void is OWNER-only"),
    @ApiResponse(responseCode = "404", description = "No invoice with this id"),
    @ApiResponse(
        responseCode = "409",
        description = "Illegal state transition, or invoice has payments recorded")
  })
  @PostMapping("/{id}/void")
  @PreAuthorize("hasRole('OWNER')")
  public Invoice voidInvoice(@PathVariable String id) {
    return service.voidInvoice(id);
  }
}
