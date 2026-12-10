package com.ledgerflow.reconciliation;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * Reconciliation endpoints. Running a reconciliation is an operational write (OWNER, ADMIN or
 * MEMBER); reads need any authenticated role (see docs/security.md).
 */
@RestController
@RequestMapping("/api/v1/reconciliation")
@Tag(name = "Reconciliation")
@SecurityRequirement(name = "bearerAuth")
public class ReconciliationController {
  private final ReconciliationService service;

  public ReconciliationController(ReconciliationService service) {
    this.service = service;
  }

  @Operation(
      summary = "Run reconciliation for one value date",
      description =
          "Two-phase matching (exact, then heuristic above a confidence "
              + "threshold) of that date's bank transactions against open invoices. "
              + "One result per transaction; unmatched transactions land in the "
              + "exceptions queue, never silently mis-posted.")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "One MatchResult per transaction for the date"),
    @ApiResponse(
        responseCode = "400",
        description = "date is missing or not a valid ISO date (yyyy-MM-dd)"),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token"),
    @ApiResponse(responseCode = "403", description = "Caller lacks OWNER, ADMIN or MEMBER")
  })
  @PostMapping("/run")
  @PreAuthorize("hasAnyRole('OWNER', 'ADMIN', 'MEMBER')")
  public List<MatchResult> run(
      @Parameter(description = "Value date to reconcile, ISO format", example = "2026-12-01")
          @RequestParam
          LocalDate date) {
    return service.runForDate(date);
  }

  @Operation(summary = "List unmatched bank transactions (the exceptions queue)")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "Bank transactions with status EXCEPTION",
        content = @Content(schema = @Schema(implementation = BankTransaction.class))),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token")
  })
  @GetMapping("/exceptions")
  @PreAuthorize("isAuthenticated()")
  public List<BankTransaction> exceptions() {
    return service.exceptions();
  }

  @Operation(
      summary = "Overall match rate, 0.0-1.0",
      description =
          "Matched transactions over all transactions. 1.0 when there are "
              + "no transactions yet.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "Match rate as a decimal"),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token")
  })
  @GetMapping("/match-rate")
  @PreAuthorize("isAuthenticated()")
  public double matchRate() {
    return service.matchRate();
  }
}
