package com.ledgerflow.payments;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * Payment endpoints. Charging runs through the Orpheus executor (ADR 0015): the {@code
 * Idempotency-Key} header makes a retried charge replay its stored result instead of charging
 * twice, and the demo {@code scenario} selects the simulated provider's outcome (see {@link
 * SimulatedPaymentProvider}). No real PSP is wired and no real money moves.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Payments")
@SecurityRequirement(name = "bearerAuth")
public class PaymentController {
  private final PaymentService service;

  public PaymentController(PaymentService service) {
    this.service = service;
  }

  @Operation(
      summary = "Charge an invoice",
      description =
          "Runs the invoice's outstanding amount through the Orpheus executor (Pre-RPC reserve "
              + "+ RPC charge + Post-RPC persist). 200 = charged (or customer action required — "
              + "see the returned status); 402 = the PSP declined the charge (failureCode and "
              + "failureKind in the body); 409 = the Idempotency-Key was already used for a "
              + "different charge, or a twin charge is in progress; 503 = the PSP could not be "
              + "reached after a status query + one retry.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "Charged, or customer action required"),
    @ApiResponse(responseCode = "400", description = "Validation failed"),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token"),
    @ApiResponse(responseCode = "402", description = "PSP declined the charge"),
    @ApiResponse(responseCode = "403", description = "Caller lacks OWNER or ADMIN"),
    @ApiResponse(responseCode = "404", description = "No invoice with this id"),
    @ApiResponse(
        responseCode = "409",
        description = "Idempotency-Key conflict, or charge already in progress"),
    @ApiResponse(responseCode = "503", description = "PSP unavailable")
  })
  @PostMapping("/invoices/{id}/charge")
  @PreAuthorize("hasAnyRole('OWNER', 'ADMIN')")
  public ResponseEntity<PaymentService.ChargeResult> charge(
      @PathVariable String id,
      @Valid @RequestBody(required = false) ChargeRequest req,
      @Parameter(description = "Idempotency-Key: replay the stored result on retry")
          @RequestHeader(value = "Idempotency-Key", required = false)
          String idempotencyKey) {
    String scenario = req == null ? null : req.scenario();
    PaymentService.ChargeResult result = service.chargeInvoice(id, idempotencyKey, scenario);
    int status = result.status() == PaymentIntentStatus.REQUIRES_PAYMENT_METHOD ? 402 : 200;
    return ResponseEntity.status(status).body(result);
  }

  /** Charge body: only the demo scenario. A real PSP takes a payment-method reference instead. */
  public record ChargeRequest(
      @Schema(
              description = "Demo scenario for the simulated provider",
              allowableValues = {
                "success",
                "insufficient_funds",
                "lost_card",
                "requires_action",
                "timeout"
              })
          String scenario) {}

  @Operation(
      summary = "Get a payment intent",
      description = "The durable record of one charge attempt: status, amount, failure if any.")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "Payment intent",
        content = @Content(schema = @Schema(implementation = PaymentIntent.class))),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token"),
    @ApiResponse(responseCode = "404", description = "No payment intent with this id")
  })
  @GetMapping("/payments/{id}")
  @PreAuthorize("isAuthenticated()")
  public PaymentIntent get(@PathVariable String id) {
    return service.getPaymentIntent(id);
  }
}
